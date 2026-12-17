package com.smartbusiness.platform.contract.application;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import com.smartbusiness.platform.budget.application.BudgetApplicationService;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.contract.application.ContractSheetQuery.ContractSort;
import com.smartbusiness.platform.contract.infrastructure.ContractMapper;
import com.smartbusiness.platform.contract.infrastructure.ContractQueryParameters;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ContractLibraryService {

    private static final List<ContractFilter> ACTIVE_OPTIONS = List.of(new ContractFilter(
            ContractFilter.Field.ACTIVE, ContractFilter.Operator.EQ, List.of("true")));

    private final ContractMapper mapper;
    private final ContractApplicationService contracts;
    private final AuthorizationGuard authorization;

    public ContractLibraryService(ContractMapper mapper, ContractApplicationService contracts, AuthorizationGuard authorization) {
        this.mapper = mapper;
        this.contracts = contracts;
        this.authorization = authorization;
    }

    public ContractSheetPage query(ContractLibraryQuery query) {
        authorization.requirePermission(ContractApplicationService.CONTRACT_VIEW);
        PageRows result = readPage(query, false);
        return new ContractSheetPage(contracts.toItems(result.rows()), result.page());
    }

    public ContractOptionPage options(ContractLibraryQuery query) {
        authorization.requirePermission(BudgetApplicationService.BUDGET_VIEW);
        PageRows result = readPage(query, true);
        return new ContractOptionPage(result.rows().stream().map(ContractApplicationService::toOption).toList(), result.page());
    }

    private PageRows readPage(ContractLibraryQuery query, boolean options) {
        DataScopeContext scope = authorization.requireAuthenticated().dataScope();
        ContractSort sort = query.effectiveSort();
        int limit = query.sheetQuery().limit();
        List<ContractFilter> filters = options ? ACTIVE_OPTIONS : query.sheetQuery().filters();
        String fingerprint = fingerprint(query, sort, filters, options);
        Cursor cursor = decodeCursor(query.sheetQuery().cursor(), fingerprint, sort.field());
        List<Map<String, Object>> rows = mapper.selectContracts(ContractQueryParameters.forLibrary(
                query.year(), filters, sort, cursor == null ? null : cursor.sortValue(), cursor == null ? null : cursor.id(),
                limit + 1, scope, options, query.search(), query.normalizedNumberSearch()));
        boolean hasNext = rows.size() > limit;
        List<Map<String, Object>> pageRows = hasNext ? rows.subList(0, limit) : rows;
        String nextCursor = hasNext ? encodeCursor(pageRows.getLast(), fingerprint, sort.field()) : null;
        return new PageRows(pageRows, new ContractSheetPage.Page(limit, hasNext, nextCursor));
    }

    private static Cursor decodeCursor(String cursor, String fingerprint, ContractSort.Field field) {
        if (cursor == null || cursor.isBlank()) return null;
        try {
            String[] parts = cursor.split("\\.", -1);
            if (parts.length != 3 || !fingerprint.equals(parts[0])) {
                throw new IllegalArgumentException("Cursor does not match the query");
            }
            String sortValue = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            Object typedValue = switch (field) {
                case GROUP_SERIAL -> Long.valueOf(sortValue);
                case YEAR -> Integer.valueOf(sortValue);
                default -> sortValue;
            };
            return new Cursor(typedValue, UUID.fromString(parts[2]).toString());
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CONTRACT_CURSOR_INVALID");
        }
    }

    private static String encodeCursor(Map<String, Object> row, String fingerprint, ContractSort.Field field) {
        String sortValue = switch (field) {
            case GROUP_SERIAL -> ContractApplicationService.stringValue(row, "group_serial");
            case YEAR -> ContractApplicationService.stringValue(row, "fiscal_year");
            case CONTRACT_NUMBER -> ContractApplicationService.stringValue(row, "contract_number_normalized");
            case NAME -> ContractApplicationService.stringValue(row, "name");
            case ACTIVE -> Boolean.toString(ContractApplicationService.boolValue(row, "active"));
            case EXPIRATION_DATE -> Objects.toString(ContractApplicationService.localDate(row, "expiration_date"), "");
        };
        return String.join(".", fingerprint, encode(sortValue), ContractApplicationService.stringValue(row, "id"));
    }

    private static String fingerprint(ContractLibraryQuery query, ContractSort sort, List<ContractFilter> filters, boolean options) {
        String canonicalFilters = filters.stream()
                .map(filter -> filter.field().name() + ':' + filter.operator().name() + ':'
                        + filter.values().stream().map(ContractLibraryService::encode).collect(Collectors.joining(",")))
                .sorted()
                .collect(Collectors.joining("\n"));
        return AuditDigest.sha256(String.join("\n", Boolean.toString(options), Objects.toString(query.year(), ""),
                encode(Objects.toString(query.search(), "")), sort.field().name(), sort.direction().name(), canonicalFilters));
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private record Cursor(Object sortValue, String id) {
    }

    private record PageRows(List<Map<String, Object>> rows, ContractSheetPage.Page page) {
    }
}
