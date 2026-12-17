package com.smartbusiness.platform.importexport;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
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
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/** Streaming XLSX reader/writer with resource limits and a formula-free import policy. */
public final class XlsxCodec {
    static final int MAX_UPLOAD_BYTES = 10 * 1024 * 1024;
    static final int MAX_SHEETS = 1;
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
        byte[] bytes = boundedCopy(input);
        List<List<String>> rows = parse(bytes);
        ImportTemplate template = templateFromEnvelope(rows, requestedModule);
        validateEnvelope(rows, template);
        return new ParsedWorkbook(template, rows.subList(3, rows.size()));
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
            if (sheets.hasNext()) throw new ImportRejectedException("WORKSHEET_LIMIT_EXCEEDED");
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

    /** Writes a human-readable workbook without an import envelope or internal protocol fields. */
    public void writeBusiness(String sheetName, List<String> headers, RowProducer producer, OutputStream output) throws IOException {
        if (headers.isEmpty() || headers.size() > MAX_COLUMNS) throw new IOException("XLSX column limit exceeded");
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
            writeRow(header, headers);
            for (var cell : header) cell.setCellStyle(headerStyle);
            sheet.createFreezePane(0, 1);
            sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, 0, 0, headers.size() - 1));
            for (int index = 0; index < headers.size(); index++) {
                sheet.setColumnWidth(index, Math.min(40, Math.max(12, headers.get(index).length() * 3)) * 256);
            }
            int[] rowNumber = {1};
            producer.produce(values -> {
                if (rowNumber[0] >= MAX_ROWS) throw new IOException("XLSX row limit exceeded");
                if (values.size() > headers.size()) throw new IOException("XLSX column limit exceeded");
                writeRow(sheet.createRow(rowNumber[0]++), values);
            });
            workbook.write(output);
        }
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
                throw new ImportRejectedException("FORMULA_CELL_FORBIDDEN");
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
