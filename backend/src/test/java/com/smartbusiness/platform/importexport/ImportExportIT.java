package com.smartbusiness.platform.importexport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.smartbusiness.platform.common.api.BusinessException;
import org.junit.jupiter.api.Test;

/** Security and format contract tests for the XLSX boundary. */
class ImportExportIT {

    @Test
    void keepsTheExactBudgetV2ContractWhileDefaultingBudgetToMonthFreeV3() {
        assertEquals("2", ImportTemplate.budgetV2().version());
        assertEquals("万元", ImportTemplate.budgetV2().unit());
        assertEquals(List.of(
                "projectName", "primaryCategoryCode", "secondaryCategoryCode", "projectStartDate", "expectedAcceptanceDate",
                "annualExpectedExpenditure", "quarterOneTotal", "quarterTwoTotal", "quarterThreeTotal", "quarterFourTotal",
                "total", "lastYearAccrual", "currentYearAccrual", "currentYearBudget", "writeOffAmount", "active",
                "contractId", "monthCode", "plannedAmount", "monthlyDetailSourceId", "monthlyDetailSourceVersion", "monthlyDetailActive",
                "departmentId", "businessGroupId", "ownerId", "sourceId", "sourceVersion"), ImportTemplate.budgetV2().columns());

        ImportTemplate current = ImportTemplate.forModule(ImportTemplate.Module.BUDGET);
        assertEquals("3", current.version());
        assertEquals("元", current.unit());
        assertEquals(List.of(
                "modelVersion", "projectName", "primaryCategoryCode", "secondaryCategoryCode", "itCategoryCode",
                "stockStatusCode", "projectStartDate", "expectedAcceptanceDate", "previousYearExecuted", "projectAmount",
                "approvalAmount", "quarterOneTotal", "quarterTwoTotal", "quarterThreeTotal", "quarterFourTotal",
                "budgetAmountDescription", "fixedAssetBudgetExcludingTax", "fixedAssetBudgetDescription",
                "fixedAssetExecuted", "remarks", "active", "contractFiscalYear", "contractId", "paymentStatusCode",
                "paymentDate", "paymentAmount", "writeOffAmount", "writeOffDate", "executionRemarks",
                "contractDetailSourceId", "contractDetailSourceVersion", "contractDetailActive", "departmentId",
                "businessGroupId", "businessGroupName", "ownerId", "ownerName", "sourceId", "sourceVersion"), current.columns());
        assertTrue(current.columns().contains("contractFiscalYear"));
        assertTrue(current.columns().contains("paymentAmount"));
        assertTrue(current.columns().contains("writeOffAmount"));
        assertFalse(current.columns().contains("monthCode"));
        assertFalse(current.columns().contains("annualExpectedExpenditure"));
        assertFalse(current.columns().contains("includedInAnnualBudget"));
        assertFalse(current.columns().contains("legacyAnnualExpectedExpenditure"));
    }

    @Test
    void selectsTheBudgetParserFromTheWorkbookEnvelope() {
        List<String> legacyRow = java.util.Collections.nCopies(ImportTemplate.budgetV2().columns().size(), "");
        XlsxCodec.ParsedWorkbook parsed = new XlsxCodec().read(
                new ByteArrayInputStream(XlsxTestWorkbook.templateWorkbook(ImportTemplate.budgetV2(), List.of(legacyRow))),
                ImportTemplate.Module.BUDGET);

        assertEquals("2", parsed.template().version());
        assertEquals(List.of(legacyRow), parsed.rows());
    }

    @Test
    void acceptsThePreviouslyIssuedBudgetV3HeaderWithoutReinterpretingItsColumns() {
        ImportTemplate legacyV3 = ImportTemplate.budgetV3Legacy();
        List<String> legacyRow = java.util.Collections.nCopies(legacyV3.columns().size(), "");
        XlsxCodec.ParsedWorkbook parsed = new XlsxCodec().read(
                new ByteArrayInputStream(XlsxTestWorkbook.templateWorkbook(legacyV3, List.of(legacyRow))),
                ImportTemplate.Module.BUDGET);

        assertEquals("3", parsed.template().version());
        assertEquals(legacyV3.columns(), parsed.template().columns());
        assertEquals(List.of(legacyRow), parsed.rows());
    }

    @Test
    void rejectsV3HeadersThatTryToMakeFormulaOrHistoricalSnapshotFieldsWritable() {
        List<String> forbiddenColumns = new java.util.ArrayList<>(ImportTemplate.budgetV3().columns());
        forbiddenColumns.add("annualExpectedExpenditure");
        forbiddenColumns.add("legacyProjectWriteOff");
        ImportTemplate tampered = new ImportTemplate(ImportTemplate.Module.BUDGET, "3", "元", forbiddenColumns);

        ImportRejectedException error = assertThrows(ImportRejectedException.class, () -> new XlsxCodec().read(
                new ByteArrayInputStream(XlsxTestWorkbook.templateWorkbook(tampered, List.of())),
                ImportTemplate.Module.BUDGET));

        assertEquals("TEMPLATE_METADATA_MISMATCH", error.code());
    }

    @Test
    void rejectsFormulaCellsBeforeTheyReachStaging() {
        XlsxCodec codec = new XlsxCodec();
        byte[] workbook = XlsxTestWorkbook.formulaWorkbook();

        ImportRejectedException error = assertThrows(ImportRejectedException.class,
                () -> codec.read(new ByteArrayInputStream(workbook), ImportTemplate.budget()));

        assertTrue(error.code().equals("FORMULA_CELL_FORBIDDEN"));
    }

    @Test
    void rejectsTemplateVersionAndUnitMismatch() {
        XlsxCodec codec = new XlsxCodec();
        byte[] workbook = XlsxTestWorkbook.dataWorkbook(List.of("version=999", "unit=元"));

        ImportRejectedException error = assertThrows(ImportRejectedException.class,
                () -> codec.read(new ByteArrayInputStream(workbook), ImportTemplate.budget()));

        assertTrue(error.code().equals("TEMPLATE_METADATA_MISMATCH"));
    }

    @Test
    void readsOnlyDataRowsFromAnExactVersionedTemplate() {
        XlsxCodec codec = new XlsxCodec();
        List<String> row = List.of("项目", "CAT_1_OPERATIONS", "", "1.000001", "0", "0", "0", "0", "", "", "", "", "", "");

        List<List<String>> parsed = codec.read(new ByteArrayInputStream(XlsxTestWorkbook.templateWorkbook(ImportTemplate.budget(), List.of(row))),
                ImportTemplate.budget());

        assertEquals(List.of(row), parsed);
    }

    @Test
    void writesRowsIncrementallyFromAProducer() throws Exception {
        XlsxCodec codec = new XlsxCodec();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        AtomicInteger produced = new AtomicInteger();
        List<String> row = java.util.Collections.nCopies(ImportTemplate.budget().columns().size(), "");

        codec.write(ImportTemplate.budget(), sink -> {
            sink.write(row);
            produced.incrementAndGet();
            sink.write(row);
            produced.incrementAndGet();
        }, output);

        assertEquals(2, produced.get());
        assertEquals(List.of(row, row), codec.read(new ByteArrayInputStream(output.toByteArray()), ImportTemplate.budget()));
    }

    @Test
    void rejectsExportRowsBeyondTheServiceBoundary() throws Exception {
        AtomicInteger written = new AtomicInteger();

        BusinessException error = assertThrows(BusinessException.class, () -> ExportService.bounded(sink -> {
            for (int index = 0; index <= ExportService.MAX_EXPORT_ROWS; index++) sink.write(List.of());
        }).produce(values -> written.incrementAndGet()));

        assertEquals("EXPORT_ROW_LIMIT_EXCEEDED", error.code());
        assertEquals(ExportService.MAX_EXPORT_ROWS, written.get());
    }

    @Test
    void rejectsExportWhoseGenerationDeadlineHasElapsedBeforeItsFirstRow() throws Exception {
        BusinessException error = assertThrows(BusinessException.class,
                () -> ExportService.bounded(sink -> sink.write(List.of()), ExportService.MAX_EXPORT_ROWS, System.nanoTime() - 1)
                        .produce(values -> { }));

        assertEquals("EXPORT_TIME_LIMIT_EXCEEDED", error.code());
    }

    @Test
    void rejectsZipBombBeforeOpeningWorkbook() {
        ImportRejectedException error = assertThrows(ImportRejectedException.class,
                () -> new XlsxCodec().read(new ByteArrayInputStream(XlsxTestWorkbook.zipBomb()), ImportTemplate.budget()));

        assertEquals("ZIP_BOMB_REJECTED", error.code());
    }

    @Test
    void rejectsRowLimitBeforeStaging() {
        ImportRejectedException error = assertThrows(ImportRejectedException.class,
                () -> new XlsxCodec().read(new ByteArrayInputStream(XlsxTestWorkbook.tooManyRows()), ImportTemplate.budget()));

        assertEquals("ROW_LIMIT_EXCEEDED", error.code());
    }

    @Test
    void escapesAllSpreadsheetFormulaPrefixes() {
        assertEquals("'=danger", SpreadsheetText.safe("=danger"));
        assertEquals("'+danger", SpreadsheetText.safe("+danger"));
        assertEquals("'-danger", SpreadsheetText.safe("-danger"));
        assertEquals("'@danger", SpreadsheetText.safe("@danger"));
        assertEquals("plain text", SpreadsheetText.safe("plain text"));
    }
}
