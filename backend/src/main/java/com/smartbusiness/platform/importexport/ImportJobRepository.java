package com.smartbusiness.platform.importexport;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.importexport.ImportModels.Error;
import com.smartbusiness.platform.importexport.ImportModels.Job;
import com.smartbusiness.platform.importexport.ImportModels.StagingRow;
import com.smartbusiness.platform.importexport.ImportModels.Status;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC persistence for disposable import metadata, staged cells, and user-visible validation errors. */
@Repository
public class ImportJobRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public ImportJobRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void create(UUID id, UUID requestedBy, ImportTemplate template, int year, String sha256) {
        jdbc.update("""
                INSERT INTO import_job (id, requested_by, module_code, fiscal_year, template_version, file_sha256, status_code,
                    created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, 'UPLOADED', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, id.toString(), requestedBy.toString(), template.module().name(), year, template.version(), sha256);
    }

    public void addRows(UUID id, List<StagingRow> rows) {
        for (StagingRow row : rows) {
            try {
                jdbc.update("INSERT INTO import_staging_row (import_job_id, `row_number`, row_json, row_sha256) VALUES (?, ?, ?, ?)",
                        id.toString(), row.rowNumber(), json.writeValueAsString(row.values()), row.hash());
            } catch (Exception exception) {
                throw new IllegalStateException("Could not store import staging row", exception);
            }
        }
        updateCounts(id, Status.UPLOADED, rows.size(), 0, 0, null);
    }

    public void replaceErrors(UUID id, List<Error> errors) {
        jdbc.update("DELETE FROM import_validation_error WHERE import_job_id = ?", id.toString());
        for (Error error : errors) {
            jdbc.update("""
                    INSERT INTO import_validation_error (import_job_id, `row_number`, column_name, error_code, message)
                    VALUES (?, ?, ?, ?, ?)
                    """, id.toString(), error.rowNumber(), error.columnName(), error.code(), error.message());
        }
    }

    public void updateCounts(UUID id, Status status, int rows, int valid, int errors, String summary) {
        jdbc.update("""
                UPDATE import_job SET status_code = ?, row_count = ?, valid_row_count = ?, error_count = ?, error_summary = ?,
                    updated_at = UTC_TIMESTAMP(6) WHERE id = ?
                """, status.name(), rows, valid, errors, summary, id.toString());
    }

    public void markConfirmed(UUID id, String key, String hash) {
        jdbc.update("""
                UPDATE import_job SET status_code = 'CONFIRMED', confirmation_key = ?, confirmation_hash = ?,
                    confirmed_at = UTC_TIMESTAMP(6), updated_at = UTC_TIMESTAMP(6) WHERE id = ?
                """, key, hash, id.toString());
    }

    public StoredJob get(UUID id) {
        return load(id, false);
    }

    /** Acquires the job row lock for confirmation-key decisions inside the caller transaction. */
    public StoredJob getForConfirmation(UUID id) {
        return load(id, true);
    }

    private StoredJob load(UUID id, boolean forUpdate) {
        List<Map<String, Object>> values = jdbc.queryForList("SELECT * FROM import_job WHERE id = ?" + (forUpdate ? " FOR UPDATE" : ""), id.toString());
        if (values.size() != 1) return null;
        Map<String, Object> row = values.getFirst();
        return new StoredJob(toJob(row, errors(id)), UUID.fromString((String) row.get("requested_by")),
                (String) row.get("confirmation_key"), (String) row.get("confirmation_hash"));
    }

    public List<StagingRow> rows(UUID id) {
        return jdbc.query("SELECT `row_number`, row_json, row_sha256 FROM import_staging_row WHERE import_job_id = ? ORDER BY `row_number`", (rs, index) -> {
            try {
                Map<String, String> values = json.readValue(rs.getString("row_json"), new TypeReference<Map<String, String>>() { });
                return new StagingRow(rs.getInt("row_number"), values, rs.getString("row_sha256"));
            } catch (Exception exception) {
                throw new IllegalStateException("Could not read import staging row", exception);
            }
        }, id.toString());
    }

    public List<Error> errors(UUID id) {
        return jdbc.query("""
                SELECT `row_number`, column_name, error_code, message FROM import_validation_error
                WHERE import_job_id = ? ORDER BY `row_number`, id
                """, (rs, index) -> new Error(rs.getInt("row_number"), rs.getString("column_name"), rs.getString("error_code"),
                rs.getString("message")), id.toString());
    }

    private Job toJob(Map<String, Object> row, List<Error> errors) {
        return new Job(UUID.fromString((String) row.get("id")), ImportTemplate.Module.valueOf((String) row.get("module_code")),
                ((Number) row.get("fiscal_year")).intValue(), (String) row.get("template_version"), (String) row.get("file_sha256"),
                Status.valueOf((String) row.get("status_code")), ((Number) row.get("row_count")).intValue(),
                ((Number) row.get("valid_row_count")).intValue(), ((Number) row.get("error_count")).intValue(),
                (String) row.get("error_summary"), errors);
    }

    public record StoredJob(Job job, UUID requestedBy, String confirmationKey, String confirmationHash) { }
}
