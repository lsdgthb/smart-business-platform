package com.smartbusiness.platform.integration.mcp;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.incident.infrastructure.BusinessIncidentRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Closed read projection for MCP. It accepts only the INCIDENT vocabulary and passes a server-derived
 * DataScopeContext into the existing repository; callers cannot select fields, tables, SQL or scope.
 */
@Service
final class RestrictedBusinessRecordService {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 100;
    private final BusinessIncidentRepository incidentRepository;

    RestrictedBusinessRecordService(BusinessIncidentRepository incidentRepository) {
        this.incidentRepository = incidentRepository;
    }

    RecordPage query(RecordQuery query, DataScopeContext scope) {
        if (query == null || scope == null || !"INCIDENT".equals(query.recordType()) || query.year() < 1000 || query.year() > 9999) {
            throw rejected();
        }
        int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
        if (limit < 1 || limit > MAX_LIMIT || invalidCode(query.statusCode()) || invalidCode(query.typeCode()) || invalidCode(query.severityCode())) {
            throw rejected();
        }
        List<Record> records = incidentRepository.selectVisible(query.year(), blank(query.statusCode()), blank(query.typeCode()),
                        blank(query.severityCode()), scope).stream()
                .limit(limit)
                .map(this::record)
                .toList();
        return new RecordPage("INCIDENT", query.year(), records, limit);
    }

    Record get(String recordType, UUID id, DataScopeContext scope) {
        if (!"INCIDENT".equals(recordType) || id == null || scope == null) throw rejected();
        Map<String, Object> row = incidentRepository.findVisibleById(id.toString(), scope);
        if (row == null) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "RECORD_NOT_FOUND");
        return record(row);
    }

    private Record record(Map<String, Object> row) {
        return new Record(
                string(row, "id"),
                intValue(row, "fiscal_year"),
                string(row, "title"),
                localDate(row, "occurred_on"),
                string(row, "type_code"),
                string(row, "severity_code"),
                string(row, "status_code"),
                money(row.get("estimated_impact_cents")),
                string(row, "department_id"),
                string(row, "business_group_id"),
                string(row, "owner_id"),
                Long.toString(longValue(row, "version")));
    }

    private static boolean invalidCode(String value) {
        return value != null && (!value.matches("[A-Z][A-Z0-9_]{0,63}"));
    }

    private static String blank(String value) { return value == null || value.isBlank() ? null : value; }
    private static String string(Map<String, Object> row, String key) {
        Object value = value(row, key);
        return value == null ? null : value.toString();
    }
    private static int intValue(Map<String, Object> row, String key) { return Integer.parseInt(string(row, key)); }
    private static long longValue(Map<String, Object> row, String key) { return Long.parseLong(string(row, key)); }
    private static LocalDate localDate(Map<String, Object> row, String key) {
        Object value = value(row, key);
        if (value instanceof Date date) return date.toLocalDate();
        if (value instanceof LocalDate date) return date;
        return value == null ? null : LocalDate.parse(value.toString());
    }

    /** Map lookups preserve SQL NULL rather than passing it through Optional, which forbids null values. */
    private static Object value(Map<String, Object> row, String key) {
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(key)) return entry.getValue();
        }
        return null;
    }
    private static MoneyCents money(Object value) {
        if (value == null) return MoneyCents.of(0);
        try {
            long cents = switch (value) {
                case BigDecimal decimal -> decimal.longValueExact();
                case BigInteger integer -> integer.longValueExact();
                case Number number -> new BigDecimal(number.toString()).longValueExact();
                default -> new BigDecimal(value.toString()).longValueExact();
            };
            return MoneyCents.of(cents);
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalStateException("Restricted record amount is invalid", exception);
        }
    }

    private static BusinessException rejected() { return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "RECORD_QUERY_NOT_ALLOWED"); }

    record RecordQuery(String recordType, int year, String statusCode, String typeCode, String severityCode, Integer limit) { }
    record RecordPage(String recordType, int year, List<Record> records, int limit) { public RecordPage { records = List.copyOf(records); } }
    record Record(String id, int year, String title, LocalDate occurredOn, String typeCode, String severityCode, String statusCode,
                  MoneyCents estimatedImpactCents, String departmentId, String businessGroupId, String ownerId, String version) { }
}
