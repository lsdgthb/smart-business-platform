package com.smartbusiness.platform.importexport;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Transport-neutral task state; raw file content intentionally has no representation here. */
public final class ImportModels {
    private ImportModels() { }

    public enum Status { UPLOADED, INVALID, VALIDATED, CONFIRMED }

    public record Job(UUID id, ImportTemplate.Module module, int year, String templateVersion, String fileSha256,
                      Status status, int rowCount, int validRowCount, int errorCount, String errorSummary,
                      List<Error> errors) { }

    public record Error(int rowNumber, String columnName, String code, String message) { }

    public record StagingRow(int rowNumber, Map<String, String> values, String hash) {
        public StagingRow { values = Map.copyOf(values); }
    }

    public record Preview(int rowCount, int validRowCount, int errorCount, List<Map<String, String>> rows, List<Error> errors) {
        public Preview { rows = List.copyOf(rows); errors = List.copyOf(errors); }
    }
}
