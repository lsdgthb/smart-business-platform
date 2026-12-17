package com.smartbusiness.platform.importexport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class ImportTemplateTest {

    @Test
    void defaultsBothCurrentBusinessModulesToV3AndKeepsContractV2ExplicitlyCompatible() {
        ImportTemplate current = ImportTemplate.forDownload(ImportTemplate.Module.CONTRACT, null);

        assertEquals("3", current.version());
        assertEquals("元", current.unit());
        assertEquals(ImportTemplate.contractV3(), current);

        ImportTemplate legacy = ImportTemplate.forDownload(ImportTemplate.Module.CONTRACT, 2);
        assertEquals("2", legacy.version());
        assertEquals(List.of(
                "contractNumber", "name", "active", "counterparty", "signedDate", "effectiveStartDate", "expirationDate",
                "totalAmount", "payableAmount", "archiveStatusCode", "contractStatusCode", "autoRenewCode",
                "exposureCode", "accrualStatusCode", "lastYearAccrual", "currentYearAccrual", "currentYearBudget",
                "writeOffAmount", "procurementMajorCode", "procurementMinorCode", "procurementFiveCode", "tb1Code",
                "tb2Code", "tb3Code", "departmentId", "businessGroupId", "ownerId", "sourceId", "sourceVersion"),
                legacy.columns());
        assertThrows(IllegalArgumentException.class,
                () -> ImportTemplate.forModuleAndVersion(ImportTemplate.Module.CONTRACT, "1"));
    }
}
