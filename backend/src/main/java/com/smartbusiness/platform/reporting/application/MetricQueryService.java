package com.smartbusiness.platform.reporting.application;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.common.time.BusinessClock;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.reporting.domain.MetricDefinition;
import com.smartbusiness.platform.reporting.domain.MetricDimension;
import com.smartbusiness.platform.reporting.domain.MetricFilterField;
import com.smartbusiness.platform.reporting.domain.MetricRegistry;
import com.smartbusiness.platform.reporting.infrastructure.MetricSqlCompiler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * The sole reporting application boundary. It validates the constrained DSL, applies the actual
 * server-derived data scope, and executes only a MetricRegistry plan through bound JDBC values.
 */
@Service
public final class MetricQueryService {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 100;
    private static final int MAX_FILTERS = 10;
    private static final int MAX_FILTER_VALUES = 100;

    private final MetricRegistry metricRegistry;
    private final MetricSqlCompiler sqlCompiler;
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final BusinessClock businessClock;

    @Autowired
    public MetricQueryService(
            MetricRegistry metricRegistry,
            MetricSqlCompiler sqlCompiler,
            NamedParameterJdbcTemplate jdbcTemplate) {
        this(metricRegistry, sqlCompiler, jdbcTemplate, BusinessClock.system());
    }

    MetricQueryService(
            MetricRegistry metricRegistry,
            MetricSqlCompiler sqlCompiler,
            NamedParameterJdbcTemplate jdbcTemplate,
            BusinessClock businessClock) {
        this.metricRegistry = metricRegistry;
        this.sqlCompiler = sqlCompiler;
        this.jdbcTemplate = jdbcTemplate;
        this.businessClock = businessClock;
    }

    /** Executes one registered metric under the supplied server-derived scope. */
    public MetricQueryResponse query(RestrictedMetricQuery query, DataScopeContext scope) {
        ValidatedMetricQuery validated = validate(query);
        if (hasCursor(query)) throw rejected("METRIC_CURSOR_NOT_ALLOWED");
        Instant asOf = resolveAsOf(query.asOf());
        return executeAggregate(validated, requireScope(scope), asOf, businessDate(asOf));
    }

    /** Reuses the registered plan and server-derived scope; every cursor is signed and bound to the full query snapshot. */
    public MetricDetailResponse details(RestrictedMetricQuery query, IamPrincipal principal) {
        ValidatedMetricQuery validated = validate(query);
        Instant asOf = resolveAsOf(query.asOf());
        LocalDate asOfDate = businessDate(asOf);
        DataScopeContext actualScope = requireScope(principal.dataScope());
        MetricQueryResponse.YearPoint selectedPoint = queryPoint(validated, actualScope, asOfDate);
        DetailCursor cursor = decodeDetailCursor(query.cursor(), validated, principal, asOf);

        if (validated.definition().plan() == com.smartbusiness.platform.reporting.domain.MetricPlan.BUDGET_QUARTER_PLANNED) {
            if (validated.limit() < 4) throw rejected("METRIC_QUARTER_DETAIL_LIMIT_NOT_ALLOWED");
            int projectLimit = validated.limit() / 4;
            List<MetricDetailResponse.Row> queriedRows = queryRows(sqlCompiler.details(
                    validated, actualScope, asOfDate,
                    cursor == null ? null : cursor.subjectLabel(), cursor == null ? null : cursor.rowId(), projectLimit + 1));
            LinkedHashSet<String> queriedProjects = new LinkedHashSet<>();
            queriedRows.forEach(row -> queriedProjects.add(row.subjectId()));
            boolean hasNext = queriedProjects.size() > projectLimit;
            List<MetricDetailResponse.Row> pageRows = takeQuarterlyProjects(queriedRows, projectLimit);
            String nextCursor = hasNext ? encodeDetailCursor(pageRows.getLast(), validated, principal, asOf) : null;
            return detailResponse(validated, actualScope, asOf, pageRows, selectedPoint, hasNext, nextCursor);
        }

        List<MetricDetailResponse.Row> queriedRows = queryRows(sqlCompiler.details(
                validated, actualScope, asOfDate,
                cursor == null ? null : cursor.subjectLabel(), cursor == null ? null : cursor.rowId(), validated.limit() + 1));
        boolean hasNext = queriedRows.size() > validated.limit();
        List<MetricDetailResponse.Row> pageRows = queriedRows.stream().limit(validated.limit()).toList();
        String nextCursor = hasNext ? encodeDetailCursor(pageRows.getLast(), validated, principal, asOf) : null;
        return detailResponse(validated, actualScope, asOf, pageRows, selectedPoint, hasNext, nextCursor);
    }

    private List<MetricDetailResponse.Row> queryRows(MetricSqlCompiler.CompiledSql compiled) {
        return jdbcTemplate.query(compiled.sql(), compiled.parameters(),
                (resultSet, rowNumber) -> new MetricDetailResponse.Row(
                        resultSet.getString("id"),
                        resultSet.getString("subject_id"),
                        resultSet.getString("subject_label"),
                        resultSet.getString("period"),
                        nullableMoney(resultSet.getObject("amount_cents")),
                        resultSet.getBoolean("is_estimated")));
    }

    private MetricDetailResponse detailResponse(
            ValidatedMetricQuery validated,
            DataScopeContext scope,
            Instant asOf,
            List<MetricDetailResponse.Row> rows,
            MetricQueryResponse.YearPoint selectedPoint,
            boolean hasNext,
            String nextCursor) {
        MetricDefinition definition = validated.definition();
        return new MetricDetailResponse(
                definition.id().name(), definition.unit(), definition.calculation(), definition.sources(), definition.version(),
                asOf, ScopeSummary.from(scope), appliedQuery(validated), rows,
                selectedPoint.amountCents(), selectedPoint.dataState(), hasNext, nextCursor);
    }

    private List<MetricDetailResponse.Row> takeQuarterlyProjects(List<MetricDetailResponse.Row> rows, int projectLimit) {
        LinkedHashSet<String> included = new LinkedHashSet<>();
        List<MetricDetailResponse.Row> page = new ArrayList<>();
        for (MetricDetailResponse.Row row : rows) {
            if (!included.contains(row.subjectId()) && included.size() == projectLimit) break;
            included.add(row.subjectId());
            page.add(row);
        }
        return page;
    }

    /** Returns every metric whose own source permission is present, rather than leaking a source the user cannot view. */
    public ReportingOverview overview(int year, DataScopeContext scope, Set<String> permissions) {
        if (year < 1000 || year > 9999) throw rejected("METRIC_YEAR_NOT_ALLOWED");
        DataScopeContext actualScope = requireScope(scope);
        Set<String> actualPermissions = permissions == null ? Set.of() : Set.copyOf(permissions);
        Instant asOf = businessClock.systemInstant();
        LocalDate asOfDate = businessClock.businessDate();
        List<Integer> comparisonYears = comparisonYears(year);
        List<MetricQueryResponse> metrics = metricRegistry.all().stream()
                .filter(definition -> actualPermissions.contains(definition.requiredPermission()))
                .map(definition -> executeOverviewMetric(
                        definition, year, comparisonYears, actualScope, asOf, asOfDate))
                .toList();
        return new ReportingOverview(year, comparisonYears, asOf, ScopeSummary.from(actualScope), metrics);
    }

    public MetricDefinition requireDefinition(String metricId) {
        return metricRegistry.require(metricId);
    }

    /** Lists only registered metric definitions whose source permission was derived by the server. */
    public List<MetricCatalogEntry> catalog(Set<String> permissions) {
        Set<String> actualPermissions = permissions == null ? Set.of() : Set.copyOf(permissions);
        return metricRegistry.all().stream()
                .filter(definition -> actualPermissions.contains(definition.requiredPermission()))
                .map(definition -> new MetricCatalogEntry(
                        definition.id().name(), definition.unit(), definition.calculation(), definition.sources(), definition.version(),
                        definition.allowedDimensions().stream().map(Enum::name).sorted().toList(),
                        definition.allowedFilters().stream().map(Enum::name).sorted().toList()))
                .toList();
    }

    private static MetricDimension overviewDimension(MetricDefinition definition) {
        return switch (definition.id()) {
            case CONTRACT_PAID -> MetricDimension.MONTH;
            case BUDGET_ANNUAL_EXPECTED -> MetricDimension.PRIMARY_CATEGORY;
            default -> definition.defaultDimension();
        };
    }

    private MetricQueryResponse executeAggregate(
            ValidatedMetricQuery validated,
            DataScopeContext scope,
            Instant asOf,
            LocalDate asOfDate) {
        MetricQueryResponse.YearPoint point = queryPoint(validated, scope, asOfDate);
        List<MetricQueryResponse.Row> rows = rowsForState(queryAggregateRows(validated, scope, asOfDate), point.dataState());
        MetricDefinition definition = validated.definition();
        return new MetricQueryResponse(
                definition.id().name(), definition.unit(), definition.calculation(), definition.sources(), definition.version(),
                asOf, ScopeSummary.from(scope), appliedQuery(validated), rows, point.dataState(), List.of(point));
    }

    private MetricQueryResponse executeOverviewMetric(
            MetricDefinition definition,
            int selectedYear,
            List<Integer> comparisonYears,
            DataScopeContext scope,
            Instant asOf,
            LocalDate asOfDate) {
        ValidatedMetricQuery selectedQuery = new ValidatedMetricQuery(
                definition, selectedYear, overviewDimension(definition), List.of(), DEFAULT_LIMIT);
        MetricQueryResponse.YearPoint selectedPoint;
        List<MetricQueryResponse.Row> selectedRows;
        try {
            selectedPoint = queryPoint(selectedQuery, scope, asOfDate);
            selectedRows = rowsForState(queryAggregateRows(selectedQuery, scope, asOfDate), selectedPoint.dataState());
        } catch (DataAccessException exception) {
            selectedPoint = failedPoint(selectedYear);
            selectedRows = List.of();
        }

        List<MetricQueryResponse.YearPoint> yearSeries = new ArrayList<>(comparisonYears.size());
        for (int comparisonYear : comparisonYears) {
            if (comparisonYear == selectedYear) {
                yearSeries.add(selectedPoint);
                continue;
            }
            ValidatedMetricQuery comparisonQuery = new ValidatedMetricQuery(
                    definition, comparisonYear, overviewDimension(definition), List.of(), DEFAULT_LIMIT);
            try {
                yearSeries.add(queryPoint(comparisonQuery, scope, asOfDate));
            } catch (DataAccessException exception) {
                yearSeries.add(failedPoint(comparisonYear));
            }
        }
        return new MetricQueryResponse(
                definition.id().name(), definition.unit(), definition.calculation(), definition.sources(), definition.version(),
                asOf, ScopeSummary.from(scope), appliedQuery(selectedQuery), selectedRows, selectedPoint.dataState(), yearSeries);
    }

    private List<MetricQueryResponse.Row> queryAggregateRows(
            ValidatedMetricQuery validated,
            DataScopeContext scope,
            LocalDate asOfDate) {
        MetricSqlCompiler.CompiledSql compiled = sqlCompiler.aggregate(validated, scope, asOfDate);
        return jdbcTemplate.query(compiled.sql(), compiled.parameters(),
                (resultSet, rowNumber) -> new MetricQueryResponse.Row(
                        resultSet.getString("group_label"), money(resultSet.getObject("amount_cents"))));
    }

    private MetricQueryResponse.YearPoint queryPoint(
            ValidatedMetricQuery validated,
            DataScopeContext scope,
            LocalDate asOfDate) {
        MetricSqlCompiler.CompiledSql totalSql = sqlCompiler.total(validated, scope, asOfDate);
        MoneyCents total = jdbcTemplate.queryForObject(totalSql.sql(), totalSql.parameters(),
                (resultSet, rowNumber) -> money(resultSet.getObject("amount_cents")));
        MetricSqlCompiler.CompiledSql stateSql = sqlCompiler.state(validated, scope, asOfDate);
        StateCounts counts = jdbcTemplate.queryForObject(stateSql.sql(), stateSql.parameters(),
                (resultSet, rowNumber) -> new StateCounts(
                        resultSet.getLong("database_record_count"),
                        resultSet.getLong("scoped_record_count"),
                        resultSet.getLong("estimated_record_count")));
        if (total == null || counts == null) throw new IllegalStateException("Registered metric state query returned no row");
        MetricDataState state = dataState(counts, total);
        MoneyCents visibleAmount = state == MetricDataState.READY || state == MetricDataState.ZERO ? total : null;
        return new MetricQueryResponse.YearPoint(validated.year(), visibleAmount, state);
    }

    private static MetricDataState dataState(StateCounts counts, MoneyCents total) {
        if (counts.databaseRecordCount() == 0) return MetricDataState.EMPTY_DATABASE;
        if (counts.scopedRecordCount() == 0) return MetricDataState.NO_RECORDS_IN_SCOPE;
        if (counts.estimatedRecordCount() == 0) return MetricDataState.NOT_ESTIMATED;
        return total.value() == 0 ? MetricDataState.ZERO : MetricDataState.READY;
    }

    private static List<MetricQueryResponse.Row> rowsForState(
            List<MetricQueryResponse.Row> rows,
            MetricDataState state) {
        return switch (state) {
            case READY, ZERO -> rows;
            case NOT_ESTIMATED, NO_RECORDS_IN_SCOPE, EMPTY_DATABASE, REQUEST_FAILED -> List.of();
        };
    }

    private static MetricQueryResponse.YearPoint failedPoint(int year) {
        return new MetricQueryResponse.YearPoint(year, null, MetricDataState.REQUEST_FAILED);
    }

    private static List<Integer> comparisonYears(int selectedYear) {
        int firstYear = Math.max(1000, Math.min(selectedYear - 2, 9995));
        return java.util.stream.IntStream.range(firstYear, firstYear + 5).boxed().toList();
    }

    private ValidatedMetricQuery validate(RestrictedMetricQuery query) {
        if (query == null) throw rejected("METRIC_QUERY_INVALID");
        if (query.year() < 1000 || query.year() > 9999) throw rejected("METRIC_YEAR_NOT_ALLOWED");
        MetricDefinition definition = metricRegistry.require(query.metricId());
        MetricDimension dimension = parseDimension(query.groupBy(), definition);
        int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
        if (limit < 1 || limit > MAX_LIMIT) throw rejected("METRIC_LIMIT_NOT_ALLOWED");
        if (query.filters().size() > MAX_FILTERS) throw rejected("METRIC_FILTER_NOT_ALLOWED");
        List<ValidatedMetricQuery.Filter> filters = new ArrayList<>();
        for (MetricFilter filter : query.filters()) {
            filters.add(validateFilter(filter, definition, query.year()));
        }
        return new ValidatedMetricQuery(definition, query.year(), dimension, filters, limit);
    }

    private MetricDimension parseDimension(String candidate, MetricDefinition definition) {
        MetricDimension dimension = definition.defaultDimension();
        if (candidate != null && !candidate.isBlank()) {
            try {
                dimension = MetricDimension.valueOf(candidate);
            } catch (IllegalArgumentException exception) {
                throw rejected("METRIC_DIMENSION_NOT_ALLOWED");
            }
        }
        if (!definition.allowedDimensions().contains(dimension)) throw rejected("METRIC_DIMENSION_NOT_ALLOWED");
        return dimension;
    }

    private ValidatedMetricQuery.Filter validateFilter(MetricFilter filter, MetricDefinition definition, int queryYear) {
        if (filter == null || filter.field() == null || filter.operator() == null) throw rejected("METRIC_FILTER_NOT_ALLOWED");
        MetricFilterField field;
        try {
            field = MetricFilterField.valueOf(filter.field());
        } catch (IllegalArgumentException exception) {
            throw rejected("METRIC_FILTER_NOT_ALLOWED");
        }
        if (!definition.allowedFilters().contains(field)) throw rejected("METRIC_FILTER_NOT_ALLOWED");
        ValidatedMetricQuery.Operator operator;
        try {
            operator = ValidatedMetricQuery.Operator.valueOf(filter.operator());
        } catch (IllegalArgumentException exception) {
            throw rejected("METRIC_OPERATOR_NOT_ALLOWED");
        }
        if (filter.values().isEmpty() || filter.values().size() > MAX_FILTER_VALUES
                || filter.values().stream().anyMatch(value -> value == null || value.isBlank() || value.length() > 64)) {
            throw rejected("METRIC_FILTER_NOT_ALLOWED");
        }
        if (operator == ValidatedMetricQuery.Operator.EQ && filter.values().size() != 1) throw rejected("METRIC_FILTER_NOT_ALLOWED");
        if (field == MetricFilterField.PAYMENT_MONTH) {
            if (operator != ValidatedMetricQuery.Operator.EQ || filter.values().size() != 1
                    || !filter.values().getFirst().matches("\\d{4}-(?:0[1-9]|1[0-2])")
                    || !filter.values().getFirst().startsWith(queryYear + "-")) {
                throw rejected("METRIC_FILTER_NOT_ALLOWED");
            }
        }
        return new ValidatedMetricQuery.Filter(field, operator, filter.values());
    }

    private MetricQueryResponse.AppliedMetricQuery appliedQuery(ValidatedMetricQuery query) {
        return new MetricQueryResponse.AppliedMetricQuery(query.year(), query.dimension().name(), query.filters().stream()
                .map(filter -> new MetricQueryResponse.AppliedFilter(filter.field().name(), filter.operator().name(), filter.values())).toList(), query.limit());
    }

    private static boolean hasCursor(RestrictedMetricQuery query) {
        return query.cursor() != null && !query.cursor().isBlank();
    }

    private DetailCursor decodeDetailCursor(
            String encoded,
            ValidatedMetricQuery query,
            IamPrincipal principal,
            Instant asOf) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            if (encoded.length() > 2_048) throw new IllegalArgumentException("cursor exceeds the maximum length");
            String[] envelope = encoded.split("\\.", -1);
            if (envelope.length != 2) throw new IllegalArgumentException("cursor has an invalid envelope");
            byte[] payload = Base64.getUrlDecoder().decode(envelope[0]);
            byte[] signature = Base64.getUrlDecoder().decode(envelope[1]);
            if (!MessageDigest.isEqual(signature, cursorSignature(payload, principal))) {
                throw new IllegalArgumentException("cursor signature is invalid");
            }
            String[] values = new String(payload, StandardCharsets.UTF_8).split("\\|", -1);
            if (values.length != 6
                    || !Integer.toString(query.year()).equals(values[0])
                    || !principal.userId().toString().equals(values[1])
                    || !scopeFingerprint(principal).equals(values[2])
                    || !queryFingerprint(query, asOf).equals(values[3])) {
                throw new IllegalArgumentException("cursor does not match the query");
            }
            String subjectLabel = new String(Base64.getUrlDecoder().decode(values[4]), StandardCharsets.UTF_8);
            UUID.fromString(values[5]);
            return new DetailCursor(subjectLabel, values[5]);
        } catch (RuntimeException exception) {
            throw rejected("METRIC_CURSOR_INVALID");
        }
    }

    private String encodeDetailCursor(
            MetricDetailResponse.Row row,
            ValidatedMetricQuery query,
            IamPrincipal principal,
            Instant asOf) {
        String payload = String.join("|", Integer.toString(query.year()), principal.userId().toString(), scopeFingerprint(principal),
                queryFingerprint(query, asOf), Base64.getUrlEncoder().withoutPadding().encodeToString(row.subjectLabel().getBytes(StandardCharsets.UTF_8)),
                row.id());
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payloadBytes) + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(cursorSignature(payloadBytes, principal));
    }

    private byte[] cursorSignature(byte[] payload, IamPrincipal principal) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(principal.getPassword().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HmacSHA256 is unavailable", exception);
        }
    }

    private String scopeFingerprint(IamPrincipal principal) {
        DataScopeContext scope = principal.dataScope();
        String canonical = Boolean.toString(scope.isAll()) + "|"
                + scope.departmentIds().stream().map(Object::toString).sorted().reduce((left, right) -> left + "," + right).orElse("") + "|"
                + scope.businessGroupIds().stream().map(Object::toString).sorted().reduce((left, right) -> left + "," + right).orElse("") + "|"
                + scope.ownerIds().stream().map(Object::toString).sorted().reduce((left, right) -> left + "," + right).orElse("");
        return AuditDigest.sha256(canonical);
    }

    private String queryFingerprint(ValidatedMetricQuery query, Instant asOf) {
        String filters = query.filters().stream()
                .map(filter -> filter.field().name() + ":" + filter.operator().name() + ":" + String.join(",", filter.values()))
                .reduce((left, right) -> left + ";" + right).orElse("");
        return AuditDigest.sha256(query.definition().id().name() + "|" + query.year() + "|" + query.dimension().name()
                + "|" + query.limit() + "|" + filters + "|" + asOf);
    }

    private record DetailCursor(String subjectLabel, String rowId) { }

    private record StateCounts(long databaseRecordCount, long scopedRecordCount, long estimatedRecordCount) { }

    private Instant resolveAsOf(Instant requested) {
        Instant now = businessClock.systemInstant();
        if (requested == null) return now;
        if (requested.isAfter(now)) throw rejected("METRIC_AS_OF_NOT_ALLOWED");
        return requested;
    }

    private static LocalDate businessDate(Instant asOf) {
        return LocalDate.ofInstant(asOf, BusinessClock.BUSINESS_ZONE);
    }

    private static DataScopeContext requireScope(DataScopeContext scope) {
        return Objects.requireNonNull(scope, "scope must be server-derived");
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
            throw new IllegalStateException("Registered metric result is outside MoneyCents range", exception);
        }
    }

    private static MoneyCents nullableMoney(Object value) {
        return value == null ? null : money(value);
    }

    private static BusinessException rejected(String code) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code);
    }
}
