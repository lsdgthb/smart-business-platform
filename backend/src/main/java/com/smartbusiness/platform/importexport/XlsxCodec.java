package com.smartbusiness.platform.importexport;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParserFactory;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/** Streaming XLSX reader/writer with resource limits and a formula-free import policy. */
public final class XlsxCodec {
    static final int MAX_UPLOAD_BYTES = 10 * 1024 * 1024;
    /** Extra non-data sheets tolerated next to the sheet being parsed (hidden dropdown options). */
    private static final int MAX_EXTRA_SHEETS = 3;
    static final int MAX_ROWS = 10_000;
    private static final int MAX_COLUMNS = 64;
    private static final int MAX_CELL_TEXT = 32_767;
    private static final long MAX_EXPANDED_BYTES = 50L * 1024 * 1024;

    public record ParsedWorkbook(ImportTemplate template, List<List<String>> rows) {
        public ParsedWorkbook {
            rows = List.copyOf(rows);
        }
    }

    public List<List<String>> read(InputStream input, ImportTemplate template) {
        byte[] bytes = boundedCopy(input);
        List<List<String>> rows = parse(bytes);
        validateEnvelope(rows, template);
        return List.copyOf(rows.subList(3, rows.size()));
    }

    /** Selects the only accepted parser from immutable workbook metadata, never from an upload query parameter. */
    public ParsedWorkbook read(InputStream input, ImportTemplate.Module requestedModule) {
        return readEnvelope(readRaw(input), requestedModule);
    }

    /** 业务版（中文表头）工作簿以表头开头，没有信封首格。 */
    public boolean hasEnvelope(List<List<String>> rows) {
        return !rows.isEmpty() && !rows.getFirst().isEmpty()
                && ImportTemplate.MARKER.equals(SpreadsheetText.restore(rows.getFirst().getFirst()));
    }

    public ParsedWorkbook readEnvelope(List<List<String>> rows, ImportTemplate.Module requestedModule) {
        ImportTemplate template = templateFromEnvelope(rows, requestedModule);
        validateEnvelope(rows, template);
        return new ParsedWorkbook(template, rows.subList(3, rows.size()));
    }

    /** Parses structure and safety limits only; the caller decides which accepted layout the rows use. */
    public List<List<String>> readRaw(InputStream input) {
        return parse(boundedCopy(input));
    }

    private List<List<String>> parse(byte[] bytes) {
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K') throw new ImportRejectedException("XLSX_SIGNATURE_INVALID");
        rejectZipBomb(bytes);
        ZipSecureFile.setMinInflateRatio(0.01d);
        ZipSecureFile.setMaxEntrySize(MAX_EXPANDED_BYTES);
        ZipSecureFile.setMaxTextSize(MAX_EXPANDED_BYTES);
        try (OPCPackage packageFile = OPCPackage.open(new ByteArrayInputStream(bytes))) {
            XSSFReader reader = new XSSFReader(packageFile);
            ReadOnlySharedStringsTable sharedStrings = new ReadOnlySharedStringsTable(packageFile);
            XSSFReader.SheetIterator sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
            if (!sheets.hasNext()) throw new ImportRejectedException("WORKSHEET_REQUIRED");
            List<List<String>> rows;
            try (InputStream sheet = sheets.next()) {
                rows = parseSheet(sheet, sharedStrings);
            }
            // Business workbooks carry a hidden option sheet next to the data sheet; only the first
            // sheet is data, but the count stays bounded so archives cannot grow arbitrarily.
            int extraSheets = 0;
            while (sheets.hasNext()) {
                sheets.next().close();
                if (++extraSheets > MAX_EXTRA_SHEETS) throw new ImportRejectedException("WORKSHEET_LIMIT_EXCEEDED");
            }
            return rows;
        } catch (ImportRejectedException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ImportRejectedException("XLSX_INVALID");
        }
    }

    /** Writes caller-produced rows immediately; the codec never retains the exported data rows. */
    public void write(ImportTemplate template, RowProducer producer, OutputStream output) throws IOException {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(100)) {
            workbook.setCompressTempFiles(true);
            var sheet = workbook.createSheet("导入数据");
            writeRow(sheet.createRow(0), List.of(ImportTemplate.MARKER));
            writeRow(sheet.createRow(1), List.of("module=" + template.module().name(), "version=" + template.version(), "unit=" + template.unit()));
            writeRow(sheet.createRow(2), template.columns());
            int[] rowNumber = {3};
            producer.produce(values -> {
                if (rowNumber[0] >= MAX_ROWS) throw new IOException("XLSX row limit exceeded");
                if (values.size() > template.columns().size()) throw new IOException("XLSX column limit exceeded");
                writeRow(sheet.createRow(rowNumber[0]++), values);
            });
            workbook.write(output);
        }
    }

    /**
     * Writes a human-readable workbook whose headers mirror the on-screen table. Cells keep real
     * numeric types, computed columns stay live Excel formulas and dropdown columns carry data
     * validation, so the file remains editable in Excel/WPS the same way as the web sheet.
     */
    public void writeBusiness(String sheetName, List<BusinessColumn> columns, BusinessRowProducer producer,
            OutputStream output) throws IOException {
        writeBusiness(sheetName, columns, 0, 0, producer, output);
    }

    /**
     * @param formulaRows blank rows below the data that are pre-filled with the computed columns, so a
     *     hand-entered row recalculates without dragging formulas down.
     * @param validationRows how far the dropdown validation reaches, covering rows the user adds later.
     */
    public void writeBusiness(String sheetName, List<BusinessColumn> columns, int formulaRows, int validationRows,
            BusinessRowProducer producer, OutputStream output) throws IOException {
        if (columns.isEmpty() || columns.size() > MAX_COLUMNS) throw new IOException("XLSX column limit exceeded");
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(100)) {
            workbook.setCompressTempFiles(true);
            var sheet = workbook.createSheet(sheetName);
            var headerStyle = workbook.createCellStyle();
            var headerFont = workbook.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);
            headerStyle.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Row header = sheet.createRow(0);
            for (int index = 0; index < columns.size(); index++) {
                String title = columns.get(index).header();
                Cell cell = header.createCell(index);
                cell.setCellValue(SpreadsheetText.safe(title));
                cell.setCellStyle(headerStyle);
                sheet.setColumnWidth(index, Math.min(40, Math.max(12, title.length() * 3)) * 256);
            }
            sheet.createFreezePane(0, 1);
            sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, 0, 0, columns.size() - 1));
            var decimalStyle = numberStyle(workbook, "#,##0.00");
            var integerStyle = numberStyle(workbook, "#,##0");
            int[] rowNumber = {1};
            producer.produce(cells -> {
                if (rowNumber[0] >= MAX_ROWS) throw new IOException("XLSX row limit exceeded");
                if (cells.size() > columns.size()) throw new IOException("XLSX column limit exceeded");
                writeBusinessCells(sheet.createRow(rowNumber[0]++), cells, decimalStyle, integerStyle);
            });
            int dataRows = rowNumber[0] - 1;
            for (int row = dataRows + 1; row <= formulaRows && row < MAX_ROWS; row++) {
                writeBusinessCells(sheet.createRow(rowNumber[0]++), scaffoldRow(columns), decimalStyle, integerStyle);
            }
            addDropdowns(workbook, sheet, columns, Math.max(dataRows, Math.min(validationRows, MAX_ROWS - 1)));
            workbook.write(output);
        }
    }

    /** A row carrying only the computed columns, used to pre-fill the manual entry area. */
    private static List<BusinessCell> scaffoldRow(List<BusinessColumn> columns) {
        List<BusinessCell> cells = new ArrayList<>(columns.size());
        for (BusinessColumn column : columns) {
            cells.add(column.formula() == null ? BusinessCell.blank() : BusinessCell.formula(column.formula()));
        }
        return cells;
    }

    private static CellStyle numberStyle(SXSSFWorkbook workbook, String format) {
        var style = workbook.createCellStyle();
        style.setDataFormat(workbook.createDataFormat().getFormat(format));
        return style;
    }

    private void writeBusinessCells(Row row, List<BusinessCell> cells, CellStyle decimalStyle, CellStyle integerStyle) {
        for (int index = 0; index < cells.size(); index++) {
            BusinessCell cell = cells.get(index);
            switch (cell.kind()) {
                case BLANK -> { }
                case TEXT, DATE -> row.createCell(index).setCellValue(SpreadsheetText.safe(cell.text()));
                case DECIMAL -> {
                    var written = row.createCell(index);
                    written.setCellValue(cell.number().doubleValue());
                    written.setCellStyle(decimalStyle);
                }
                case INTEGER -> {
                    var written = row.createCell(index);
                    written.setCellValue(cell.number().doubleValue());
                    written.setCellStyle(integerStyle);
                }
                case FORMULA -> {
                    // 计算列都是金额列，沿用千分位格式，改数后重算结果与页面一致。
                    var written = row.createCell(index);
                    written.setCellFormula(cell.formula().replace("{row}", Integer.toString(row.getRowNum() + 1)));
                    written.setCellStyle(decimalStyle);
                }
            }
        }
    }

    /** Backs dropdown columns with a hidden option sheet plus Excel data validation over the written range. */
    private void addDropdowns(SXSSFWorkbook workbook, SXSSFSheet sheet, List<BusinessColumn> columns, int lastDataRow) {
        List<Integer> dropdownIndexes = new ArrayList<>();
        List<List<String>> optionSets = new ArrayList<>();
        for (int index = 0; index < columns.size(); index++) {
            List<String> values = columns.get(index).options().stream()
                    .filter(option -> option != null && !option.isBlank()).distinct().toList();
            if (values.isEmpty()) continue;
            dropdownIndexes.add(index);
            optionSets.add(values);
        }
        if (dropdownIndexes.isEmpty() || lastDataRow < 1) return;
        var optionsSheet = workbook.createSheet(OPTIONS_SHEET);
        int longest = optionSets.stream().mapToInt(List::size).max().orElse(0);
        for (int offset = 0; offset < longest; offset++) {
            var target = optionsSheet.createRow(offset);
            for (int position = 0; position < optionSets.size(); position++) {
                List<String> values = optionSets.get(position);
                if (offset < values.size()) target.createCell(position).setCellValue(values.get(offset));
            }
        }
        var helper = sheet.getDataValidationHelper();
        for (int position = 0; position < optionSets.size(); position++) {
            String letter = CellReference.convertNumToColString(position);
            var constraint = helper.createFormulaListConstraint(
                    OPTIONS_SHEET + "!$" + letter + "$1:$" + letter + "$" + optionSets.get(position).size());
            int column = dropdownIndexes.get(position);
            var validation = helper.createValidation(constraint, new CellRangeAddressList(1, lastDataRow, column, column));
            validation.setSuppressDropDownArrow(true);
            validation.setEmptyCellAllowed(true);
            validation.setErrorStyle(DataValidation.ErrorStyle.WARNING);
            validation.setShowErrorBox(true);
            validation.createErrorBox("建议选项", "该列在页面上是下拉选择，建议使用列表中的值。");
            sheet.addValidationData(validation);
        }
        workbook.setSheetHidden(workbook.getSheetIndex(optionsSheet), true);
    }

    private static final String OPTIONS_SHEET = "Options";

    /**
     * Header of a business workbook column: its title, the options that make it a dropdown, and the
     * row-relative formula that keeps a computed column live for hand-entered rows.
     */
    public record BusinessColumn(String header, List<String> options, String formula) {
        public BusinessColumn {
            options = List.copyOf(options);
        }

        public static BusinessColumn text(String header) {
            return new BusinessColumn(header, List.of(), null);
        }

        public static BusinessColumn dropdown(String header, List<String> options) {
            return new BusinessColumn(header, options, null);
        }

        /** {@code {row}} inside the template is replaced per row, so it also works on blank rows. */
        public static BusinessColumn computed(String header, String formulaTemplate) {
            String normalized = formulaTemplate.startsWith("=") ? formulaTemplate.substring(1) : formulaTemplate;
            return new BusinessColumn(header, List.of(), normalized);
        }
    }

    /**
     * A cell of a business workbook. {@code BLANK} writes no cell at all so formulas can tell an
     * empty value apart from a zero; {@code FORMULA} templates use {@code {row}} for the Excel row.
     */
    public record BusinessCell(Kind kind, String text, BigDecimal number, String formula) {
        public enum Kind { BLANK, TEXT, DECIMAL, INTEGER, DATE, FORMULA }

        private static final BusinessCell BLANK_CELL = new BusinessCell(Kind.BLANK, "", null, null);

        public static BusinessCell blank() {
            return BLANK_CELL;
        }

        public static BusinessCell text(String value) {
            return value == null || value.isEmpty() ? BLANK_CELL : new BusinessCell(Kind.TEXT, value, null, null);
        }

        public static BusinessCell date(LocalDate value) {
            return value == null ? BLANK_CELL : new BusinessCell(Kind.DATE, value.toString(), null, null);
        }

        /** Amounts are stored as cents on the server but exported as yuan numbers. */
        public static BusinessCell cents(Long cents) {
            return cents == null ? BLANK_CELL : new BusinessCell(Kind.DECIMAL, null, BigDecimal.valueOf(cents, 2), null);
        }

        public static BusinessCell whole(Long value) {
            return value == null ? BLANK_CELL : new BusinessCell(Kind.INTEGER, null, BigDecimal.valueOf(value), null);
        }

        /** POI stores formulas without the leading sign, so accept either spelling here. */
        public static BusinessCell formula(String template) {
            String normalized = template.startsWith("=") ? template.substring(1) : template;
            return new BusinessCell(Kind.FORMULA, null, null, normalized);
        }
    }

    @FunctionalInterface
    public interface BusinessRowProducer {
        void produce(BusinessRowSink sink) throws IOException;
    }

    @FunctionalInterface
    public interface BusinessRowSink {
        void write(List<BusinessCell> cells) throws IOException;
    }

    @FunctionalInterface
    public interface RowProducer {
        void produce(RowSink sink) throws IOException;
    }

    @FunctionalInterface
    public interface RowSink {
        void write(List<String> values) throws IOException;
    }

    private void writeRow(Row row, List<String> values) {
        for (int index = 0; index < values.size(); index++) row.createCell(index).setCellValue(SpreadsheetText.safe(values.get(index)));
    }

    private byte[] boundedCopy(InputStream input) {
        try (input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                if (output.size() + count > MAX_UPLOAD_BYTES) throw new ImportRejectedException("FILE_SIZE_EXCEEDED");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        } catch (ImportRejectedException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new ImportRejectedException("UPLOAD_UNREADABLE");
        }
    }

    private void rejectZipBomb(byte[] bytes) {
        long expanded = 0;
        int entries = 0;
        try (ZipArchiveInputStream zip = new ZipArchiveInputStream(new ByteArrayInputStream(bytes))) {
            ZipArchiveEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > 100) throw new ImportRejectedException("ZIP_ENTRY_LIMIT_EXCEEDED");
                if (!zip.canReadEntryData(entry)) throw new ImportRejectedException("XLSX_INVALID");
                int count;
                while ((count = zip.read(buffer)) >= 0) {
                    expanded += count;
                    if (expanded > MAX_EXPANDED_BYTES) throw new ImportRejectedException("ZIP_BOMB_REJECTED");
                }
            }
        } catch (ImportRejectedException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new ImportRejectedException("XLSX_INVALID");
        }
    }

    private List<List<String>> parseSheet(InputStream stream, ReadOnlySharedStringsTable sharedStrings) throws Exception {
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        XMLReader reader = factory.newSAXParser().getXMLReader();
        reader.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        SheetHandler handler = new SheetHandler(sharedStrings);
        reader.setContentHandler(handler);
        reader.parse(new InputSource(stream));
        return handler.rows();
    }

    private void validateEnvelope(List<List<String>> rows, ImportTemplate template) {
        if (rows.size() < 3 || rows.getFirst().isEmpty() || !ImportTemplate.MARKER.equals(rows.getFirst().getFirst())) {
            throw new ImportRejectedException("TEMPLATE_METADATA_MISMATCH");
        }
        Map<String, String> metadata = new HashMap<>();
        for (String value : rows.get(1)) {
            int split = value.indexOf('=');
            if (split > 0) metadata.put(value.substring(0, split), value.substring(split + 1));
        }
        if (!template.module().name().equals(metadata.get("module")) || !template.version().equals(metadata.get("version"))
                || !template.unit().equals(metadata.get("unit")) || !template.columns().equals(rows.get(2))) {
            throw new ImportRejectedException("TEMPLATE_METADATA_MISMATCH");
        }
    }

    private ImportTemplate templateFromEnvelope(List<List<String>> rows, ImportTemplate.Module requestedModule) {
        if (rows.size() < 3 || rows.getFirst().isEmpty() || !ImportTemplate.MARKER.equals(rows.getFirst().getFirst())) {
            throw new ImportRejectedException("TEMPLATE_METADATA_MISMATCH");
        }
        Map<String, String> metadata = metadata(rows.get(1));
        if (!requestedModule.name().equals(metadata.get("module"))) {
            throw new ImportRejectedException("TEMPLATE_METADATA_MISMATCH");
        }
        try {
            ImportTemplate selected = ImportTemplate.forModuleAndVersion(requestedModule, metadata.get("version"));
            if (requestedModule == ImportTemplate.Module.BUDGET && "3".equals(selected.version())
                    && ImportTemplate.budgetV3Legacy().columns().equals(rows.get(2))) {
                return ImportTemplate.budgetV3Legacy();
            }
            return selected;
        } catch (IllegalArgumentException exception) {
            throw new ImportRejectedException("TEMPLATE_VERSION_UNSUPPORTED");
        }
    }

    private static Map<String, String> metadata(List<String> row) {
        Map<String, String> metadata = new HashMap<>();
        for (String value : row) {
            int split = value.indexOf('=');
            if (split > 0) metadata.put(value.substring(0, split), value.substring(split + 1));
        }
        return metadata;
    }

    private static final class SheetHandler extends DefaultHandler {
        private final ReadOnlySharedStringsTable sharedStrings;
        private final List<List<String>> rows = new ArrayList<>();
        private Map<Integer, String> currentRow;
        private String cellType;
        private int currentColumn;
        private StringBuilder text;
        private boolean readingValue;
        private int rowCount;

        private SheetHandler(ReadOnlySharedStringsTable sharedStrings) { this.sharedStrings = sharedStrings; }

        @Override
        public void startElement(String uri, String local, String name, Attributes attributes) {
            if ("row".equals(local)) {
                if (++rowCount > MAX_ROWS) throw new ImportRejectedException("ROW_LIMIT_EXCEEDED");
                currentRow = new HashMap<>();
            } else if ("c".equals(local)) {
                currentColumn = columnIndex(attributes.getValue("r"));
                if (currentColumn >= MAX_COLUMNS) throw new ImportRejectedException("COLUMN_LIMIT_EXCEEDED");
                cellType = attributes.getValue("t");
                text = new StringBuilder();
            } else if ("f".equals(local)) {
                // 业务模板把计算列写成 Excel 公式。这里只读取缓存值：公式文本本身永不执行，
                // 计算列在服务端一律按业务口径重算，不信任表格软件的结果。
                readingValue = false;
            } else if ("v".equals(local) || "t".equals(local)) {
                readingValue = true;
            }
        }

        @Override
        public void characters(char[] characters, int start, int length) {
            if (readingValue && text != null) {
                if (text.length() + length > MAX_CELL_TEXT) throw new ImportRejectedException("CELL_TEXT_LIMIT_EXCEEDED");
                text.append(characters, start, length);
            }
        }

        @Override
        public void endElement(String uri, String local, String name) {
            if ("v".equals(local) || "t".equals(local)) readingValue = false;
            else if ("c".equals(local)) {
                String value = text == null ? "" : text.toString();
                if ("s".equals(cellType)) value = sharedStrings.getItemAt(Integer.parseInt(value)).getString();
                currentRow.put(currentColumn, value);
            } else if ("row".equals(local)) {
                int width = currentRow.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1) + 1;
                List<String> values = new ArrayList<>();
                for (int index = 0; index < width; index++) values.add(currentRow.getOrDefault(index, ""));
                rows.add(List.copyOf(values));
            }
        }

        private List<List<String>> rows() { return List.copyOf(rows); }

        private int columnIndex(String reference) {
            if (reference == null || reference.isBlank()) throw new ImportRejectedException("CELL_REFERENCE_INVALID");
            int result = 0;
            int index = 0;
            while (index < reference.length() && Character.isLetter(reference.charAt(index))) {
                int letter = Character.toUpperCase(reference.charAt(index)) - 'A' + 1;
                if (letter < 1 || letter > 26 || result > (MAX_COLUMNS - letter) / 26) {
                    throw new ImportRejectedException("COLUMN_LIMIT_EXCEEDED");
                }
                result = result * 26 + letter;
                index++;
            }
            if (index == 0 || index == reference.length()) throw new ImportRejectedException("CELL_REFERENCE_INVALID");
            while (index < reference.length()) {
                if (!Character.isDigit(reference.charAt(index++))) throw new ImportRejectedException("CELL_REFERENCE_INVALID");
            }
            return result - 1;
        }
    }
}
