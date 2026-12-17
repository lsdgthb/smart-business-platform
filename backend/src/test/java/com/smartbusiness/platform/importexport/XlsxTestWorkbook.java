package com.smartbusiness.platform.importexport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class XlsxTestWorkbook {
    private XlsxTestWorkbook() { }

    static byte[] formulaWorkbook() {
        return workbook("<row r=\"1\"><c r=\"A1\"><f>1+1</f><v>2</v></c></row>");
    }

    static byte[] dataWorkbook(List<String> metadata) {
        StringBuilder cells = new StringBuilder("<row r=\"1\">");
        for (int index = 0; index < metadata.size(); index++) {
            cells.append("<c r=\"").append(columnName(index)).append("1\" t=\"inlineStr\"><is><t>")
                    .append(metadata.get(index)).append("</t></is></c>");
        }
        cells.append("</row>");
        return workbook(cells.toString());
    }

    static byte[] templateWorkbook(ImportTemplate template, List<List<String>> data) {
        StringBuilder rows = new StringBuilder();
        rows.append(row(1, List.of(ImportTemplate.MARKER)));
        rows.append(row(2, List.of("module=" + template.module().name(), "version=" + template.version(), "unit=" + template.unit())));
        rows.append(row(3, template.columns()));
        for (int index = 0; index < data.size(); index++) rows.append(row(index + 4, data.get(index)));
        return workbook(rows.toString());
    }

    static byte[] tooManyRows() {
        StringBuilder rows = new StringBuilder();
        for (int index = 1; index <= XlsxCodec.MAX_ROWS + 1; index++) rows.append(row(index, List.of("x")));
        return workbook(rows.toString());
    }

    static byte[] zipBomb() {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream(); ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            zip.write(new byte[51 * 1024 * 1024]);
            zip.closeEntry();
            zip.finish();
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String columnName(int index) {
        StringBuilder column = new StringBuilder();
        for (int value = index + 1; value > 0; value /= 26) {
            value--;
            column.insert(0, (char) ('A' + value % 26));
        }
        return column.toString();
    }

    private static String row(int number, List<String> values) {
        StringBuilder row = new StringBuilder("<row r=\"").append(number).append("\">");
        for (int index = 0; index < values.size(); index++) {
            row.append("<c r=\"").append(columnName(index)).append(number).append("\" t=\"inlineStr\"><is><t>")
                    .append(values.get(index)).append("</t></is></c>");
        }
        return row.append("</row>").toString();
    }

    private static byte[] workbook(String rowXml) {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream(); ZipOutputStream zip = new ZipOutputStream(output)) {
            write(zip, "[Content_Types].xml", """
                    <?xml version=\"1.0\" encoding=\"UTF-8\"?>
                    <Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">
                      <Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>
                      <Default Extension=\"xml\" ContentType=\"application/xml\"/>
                      <Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>
                      <Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>
                    </Types>
                    """);
            write(zip, "_rels/.rels", """
                    <Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">
                      <Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>
                    </Relationships>
                    """);
            write(zip, "xl/workbook.xml", """
                    <workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">
                      <sheets><sheet name=\"导入数据\" sheetId=\"1\" r:id=\"rId1\"/></sheets>
                    </workbook>
                    """);
            write(zip, "xl/_rels/workbook.xml.rels", """
                    <Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">
                      <Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>
                    </Relationships>
                    """);
            write(zip, "xl/worksheets/sheet1.xml", """
                    <worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>%s</sheetData></worksheet>
                    """.formatted(rowXml));
            zip.finish();
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void write(ZipOutputStream zip, String path, String body) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(body.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
