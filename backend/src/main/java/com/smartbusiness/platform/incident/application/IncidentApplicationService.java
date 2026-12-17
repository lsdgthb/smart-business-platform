package com.smartbusiness.platform.incident.application;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.AuditWriter;
import com.smartbusiness.platform.common.audit.WriteFailureAuditor;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.IdempotencyService;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.common.idempotency.Route;
import com.smartbusiness.platform.common.money.MoneyCents;
import com.smartbusiness.platform.dictionary.DictionaryResolver;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.iam.authorization.DataScopeResource;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.incident.domain.IncidentStatus;
import com.smartbusiness.platform.incident.infrastructure.BusinessIncidentRepository;
import com.smartbusiness.platform.year.FiscalYearService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Owns incident ledger commands, server-side association checks and scope-filtered read projections. */
@Service
public class IncidentApplicationService {

    public static final String INCIDENT_VIEW = "INCIDENT_VIEW";
    public static final String INCIDENT_EDIT = "INCIDENT_EDIT";
    private static final Route CREATE_ROUTE = new Route("/api/v1/incidents");
    private static final Route UPDATE_ROUTE = new Route("/api/v1/incidents/{id}");
    private static final Logger LOGGER = LoggerFactory.getLogger(IncidentApplicationService.class);

    private final BusinessIncidentRepository repository;
    private final DictionaryResolver dictionaryResolver;
    private final FiscalYearService fiscalYearService;
    private final AuthorizationGuard authorizationGuard;
    private final IdempotencyService idempotencyService;
    private final AuditWriter auditWriter;
    private final WriteFailureAuditor writeFailureAuditor;
    private final IncidentAssociationLockProbe associationLockProbe;
    private final ObjectMapper objectMapper;

    public IncidentApplicationService(
            BusinessIncidentRepository repository,
            DictionaryResolver dictionaryResolver,
            FiscalYearService fiscalYearService,
            AuthorizationGuard authorizationGuard,
            IdempotencyService idempotencyService,
            AuditWriter auditWriter,
            WriteFailureAuditor writeFailureAuditor,
            IncidentAssociationLockProbe associationLockProbe,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.dictionaryResolver = dictionaryResolver;
        this.fiscalYearService = fiscalYearService;
        this.authorizationGuard = authorizationGuard;
        this.idempotencyService = idempotencyService;
        this.auditWriter = auditWriter;
        this.writeFailureAuditor = writeFailureAuditor;
        this.associationLockProbe = associationLockProbe;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public BusinessIncident create(IncidentCommand command, Actor actor, IdempotencyKey idempotencyKey, RequestHash requestHash) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        try {
            requireActor(principal, actor);
            validateCommand(command);
            if (command.version() != null) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_VERSION_ON_CREATE_INVALID");
            }
            authorizationGuard.requireWrite(INCIDENT_EDIT, resource(command));
            return idempotencyService.execute(actor, CREATE_ROUTE, idempotencyKey, requestHash,
                    new TypeReference<BusinessIncident>() { }, () -> createOne(command, principal));
        } catch (RuntimeException exception) {
            auditFailure(principal, "create", "CREATED", requestHash, exception);
            throw exception;
        }
    }

    @Transactional
    public BusinessIncident update(
            UUID id, IncidentCommand command, Actor actor, IdempotencyKey idempotencyKey, RequestHash requestHash) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        try {
            requireActor(principal, actor);
            validateCommand(command);
            return idempotencyService.execute(actor, UPDATE_ROUTE, idempotencyKey, requestHash,
                    new TypeReference<BusinessIncident>() { }, () -> updateOne(id, command, principal));
        } catch (RuntimeException exception) {
            auditFailure(principal, id.toString(), "UPDATED", requestHash, exception);
            throw exception;
        }
    }

    public IncidentPage query(
            int year, String statusCode, String typeCode, String severityCode, int page, int pageSize) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(INCIDENT_VIEW);
        if (page < 1 || pageSize < 1 || pageSize > 100) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_PAGE_INVALID");
        }
        String status = blank(statusCode);
        String type = blank(typeCode);
        String severity = blank(severityCode);
        long total = repository.countVisible(year, status, type, severity, principal.dataScope());
        List<BusinessIncident> items = toIncidents(repository.selectVisible(
                year, status, type, severity, principal.dataScope(), pageSize, (long) (page - 1) * pageSize),
                principal.dataScope());
        return new IncidentPage(items, page, pageSize, total, (long) page * pageSize < total);
    }

    public BusinessIncident get(UUID id) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(INCIDENT_VIEW);
        Map<String, Object> row = repository.findVisibleById(id.toString(), principal.dataScope());
        if (row == null) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_NOT_FOUND");
        return toIncidents(List.of(row), principal.dataScope()).getFirst();
    }

    public IncidentWarningPage queryWarnings(int year, int page, int pageSize) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(INCIDENT_VIEW);
        if (page < 1 || pageSize < 1 || pageSize > 100) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_WARNING_PAGE_INVALID");
        }
        long ruleResults = repository.countVisibleActiveBudgetProjects(year, principal.dataScope());
        long total = repository.countVisibleQuarterMismatches(year, principal.dataScope());
        List<IncidentWarning> items = repository.selectVisibleQuarterMismatches(
                        year, principal.dataScope(), pageSize, (long) (page - 1) * pageSize).stream()
                .map(this::toWarning)
                .toList();
        IncidentWarningPage.CheckState state = ruleResults == 0
                ? IncidentWarningPage.CheckState.NO_RULE_RESULTS
                : total == 0 ? IncidentWarningPage.CheckState.NO_WARNINGS : IncidentWarningPage.CheckState.RESULTS;
        return new IncidentWarningPage(items, page, pageSize, total, (long) page * pageSize < total, state);
    }

    private IncidentWarning toWarning(Map<String, Object> row) {
        return new IncidentWarning(
                "QUARTER_TOTAL_MISMATCH",
                uuid(row, "id"),
                string(row, "project_name"),
                integerText(row, "annual_expected_expenditure_cents"),
                integerText(row, "quarter_plan_total_cents"),
                integerText(row, "difference_cents"));
    }

    private String integerText(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value instanceof java.math.BigDecimal decimal) return decimal.toBigIntegerExact().toString();
        if (value instanceof Number number) return java.math.BigInteger.valueOf(number.longValue()).toString();
        return new java.math.BigInteger(String.valueOf(value)).toString();
    }

    public List<BusinessIncident.IncidentContractSummary> contractOptions(int year) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(INCIDENT_VIEW);
        return repository.selectActiveContractOptions(year, principal.dataScope()).stream()
                .map(row -> new BusinessIncident.IncidentContractSummary(uuid(row, "id"), string(row, "contract_number_raw"), string(row, "name"))).toList();
    }

    public List<BusinessIncident.IncidentBudgetProjectSummary> budgetProjectOptions(int year) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizationGuard.requirePermission(INCIDENT_VIEW);
        return repository.selectActiveBudgetProjectOptions(year, principal.dataScope()).stream()
                .map(row -> new BusinessIncident.IncidentBudgetProjectSummary(uuid(row, "id"), string(row, "project_name"))).toList();
    }

    private BusinessIncident createOne(IncidentCommand command, IamPrincipal principal) {
        fiscalYearService.assertWritable(command.year());
        validateDictionaries(command);
        validateAssociations(command, principal);
        UUID id = UUID.randomUUID();
        Map<String, Object> values = values(id, command, principal);
        repository.insert(values);
        repository.synchronizeContractAssociations(id.toString(), command.year(), canonicalIds(command.contractIds()), principal.userId().toString());
        repository.synchronizeBudgetProjectAssociations(id.toString(), command.year(), canonicalIds(command.budgetProjectIds()), principal.userId().toString());
        BusinessIncident result = getPersisted(id, principal.dataScope());
        audit(principal, null, result, "CREATED");
        return result;
    }

    private BusinessIncident updateOne(UUID id, IncidentCommand command, IamPrincipal principal) {
        Map<String, Object> before = repository.lockById(id.toString());
        if (before == null || intValue(before, "fiscal_year") != command.year()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_NOT_FOUND");
        }
        BusinessIncident beforeSnapshot = toIncidents(List.of(before), principal.dataScope()).getFirst();
        authorizationGuard.requireWrite(INCIDENT_EDIT, resource(before));
        authorizationGuard.requireWrite(INCIDENT_EDIT, resource(command));
        if (command.version() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_VERSION_INVALID");
        }
        long expectedVersion = parseVersion(command.version());
        if (longValue(before, "version") != expectedVersion) {
            throw new OptimisticLockingFailureException("Incident version does not match");
        }
        fiscalYearService.assertWritable(command.year());
        validateDictionaries(command);
        AssociationRetention retention = invisibleAssociationRetention(id, principal.dataScope());
        validateAssociations(
                command.year(),
                excluding(command.contractIds(), retention.contractIds()),
                excluding(command.budgetProjectIds(), retention.budgetProjectIds()),
                principal);
        Map<String, Object> values = values(id, command, principal);
        values.put("expectedVersion", expectedVersion);
        if (repository.update(values) != 1) throw new OptimisticLockingFailureException("Incident changed while saving");
        repository.synchronizeContractAssociations(id.toString(), command.year(),
                retained(command.contractIds(), retention.contractIds()), principal.userId().toString());
        repository.synchronizeBudgetProjectAssociations(id.toString(), command.year(),
                retained(command.budgetProjectIds(), retention.budgetProjectIds()), principal.userId().toString());
        BusinessIncident result = getPersisted(id, principal.dataScope());
        audit(principal, beforeSnapshot, result, command.active() ? "UPDATED" : "DEACTIVATED");
        return result;
    }

    private void validateCommand(IncidentCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.title() == null || command.title().isBlank() || command.occurredOn() == null
                || command.description() == null || command.description().isBlank()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_FIELDS_INVALID");
        }
        IncidentStatus.require(command.statusCode()).requireResolvedAt(command.resolvedAt());
        requireDistinct(command.contractIds(), "DUPLICATE_INCIDENT_CONTRACT");
        requireDistinct(command.budgetProjectIds(), "DUPLICATE_INCIDENT_BUDGET_PROJECT");
    }

    private void validateDictionaries(IncidentCommand command) {
        dictionaryResolver.requireActive(command.typeCode(), "INCIDENT_TYPE", command.year());
        dictionaryResolver.requireActive(command.severityCode(), "INCIDENT_SEVERITY", command.year());
        dictionaryResolver.requireActive(command.statusCode(), "INCIDENT_STATUS", command.year());
    }

    private void validateAssociations(IncidentCommand command, IamPrincipal principal) {
        validateAssociations(command.year(), command.contractIds(), command.budgetProjectIds(), principal);
    }

    private void validateAssociations(
            int year, List<UUID> contractIds, List<UUID> budgetProjectIds, IamPrincipal principal) {
        for (UUID contractId : canonicalIds(contractIds)) {
            Map<String, Object> contract = repository.lockActiveContract(year, contractId);
            if (contract == null) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_CONTRACT_UNAVAILABLE");
            associationLockProbe.afterContractLockAcquired(contractId);
            authorizationGuard.requireScope(resource(contract));
        }
        for (UUID projectId : canonicalIds(budgetProjectIds)) {
            Map<String, Object> project = repository.lockActiveBudgetProject(year, projectId);
            if (project == null) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_BUDGET_PROJECT_UNAVAILABLE");
            associationLockProbe.afterBudgetProjectLockAcquired(projectId);
            authorizationGuard.requireScope(resource(project));
        }
    }

    private AssociationRetention invisibleAssociationRetention(UUID incidentId, DataScopeContext scope) {
        Set<UUID> contractIds = new HashSet<>();
        for (Map<String, Object> row : repository.selectContractsByIncidentIds(List.of(incidentId.toString()))) {
            if (!scope.allows(resource(row))) contractIds.add(uuid(row, "id"));
        }
        Set<UUID> budgetProjectIds = new HashSet<>();
        for (Map<String, Object> row : repository.selectBudgetProjectsByIncidentIds(List.of(incidentId.toString()))) {
            if (!scope.allows(resource(row))) budgetProjectIds.add(uuid(row, "id"));
        }
        return new AssociationRetention(Set.copyOf(contractIds), Set.copyOf(budgetProjectIds));
    }

    private static List<UUID> excluding(List<UUID> submitted, Set<UUID> retainedInvisible) {
        return submitted.stream().filter(id -> !retainedInvisible.contains(id)).toList();
    }

    private static List<UUID> retained(List<UUID> submitted, Set<UUID> retainedInvisible) {
        return java.util.stream.Stream.concat(submitted.stream(), retainedInvisible.stream())
                .distinct().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    private List<BusinessIncident> toIncidents(List<Map<String, Object>> rows, DataScopeContext scope) {
        if (rows.isEmpty()) return List.of();
        List<String> ids = rows.stream().map(row -> string(row, "id")).toList();
        Map<String, List<BusinessIncident.IncidentContractSummary>> contracts = new HashMap<>();
        for (Map<String, Object> row : repository.selectContractsByIncidentIds(ids)) {
            if (scope.allows(resource(row))) {
                contracts.computeIfAbsent(string(row, "incident_id"), ignored -> new ArrayList<>()).add(
                        new BusinessIncident.IncidentContractSummary(uuid(row, "id"), string(row, "contract_number_raw"), string(row, "name")));
            }
        }
        Map<String, List<BusinessIncident.IncidentBudgetProjectSummary>> projects = new HashMap<>();
        for (Map<String, Object> row : repository.selectBudgetProjectsByIncidentIds(ids)) {
            if (scope.allows(resource(row))) {
                projects.computeIfAbsent(string(row, "incident_id"), ignored -> new ArrayList<>()).add(
                        new BusinessIncident.IncidentBudgetProjectSummary(uuid(row, "id"), string(row, "project_name")));
            }
        }
        return rows.stream().map(row -> new BusinessIncident(
                uuid(row, "id"), intValue(row, "fiscal_year"), string(row, "title"), date(row, "occurred_on"),
                string(row, "type_code"), string(row, "severity_code"), string(row, "status_code"), string(row, "description"),
                string(row, "impact_description"), cents(row, "estimated_impact_cents"), string(row, "responsible_person"),
                string(row, "responsible_department"), string(row, "measures_taken"), string(row, "follow_up"),
                string(row, "resolution"), date(row, "resolved_at"), bool(row, "active"), uuid(row, "department_id"),
                uuid(row, "business_group_id"), uuid(row, "owner_id"), longValue(row, "version"),
                contracts.getOrDefault(string(row, "id"), List.of()), projects.getOrDefault(string(row, "id"), List.of()))).toList();
    }

    private BusinessIncident getPersisted(UUID id, DataScopeContext scope) {
        Map<String, Object> row = repository.lockById(id.toString());
        if (row == null) throw new IllegalStateException("Incident disappeared after write");
        return toIncidents(List.of(row), scope).getFirst();
    }

    private Map<String, Object> values(UUID id, IncidentCommand command, IamPrincipal principal) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", id.toString()); values.put("year", command.year()); values.put("title", command.title().trim());
        values.put("occurredOn", command.occurredOn()); values.put("typeCode", command.typeCode());
        values.put("severityCode", command.severityCode()); values.put("statusCode", command.statusCode());
        values.put("description", command.description().trim()); values.put("impactDescription", blank(command.impactDescription()));
        values.put("estimatedImpactCents", command.estimatedImpactCents() == null ? null : command.estimatedImpactCents().value());
        values.put("responsiblePerson", blank(command.responsiblePerson())); values.put("responsibleDepartment", blank(command.responsibleDepartment()));
        values.put("measuresTaken", blank(command.measuresTaken())); values.put("followUp", blank(command.followUp()));
        values.put("resolution", blank(command.resolution())); values.put("resolvedAt", command.resolvedAt()); values.put("active", command.active());
        values.put("departmentId", uuidString(command.departmentId())); values.put("businessGroupId", uuidString(command.businessGroupId()));
        values.put("ownerId", uuidString(command.ownerId())); values.put("actorId", principal.userId().toString());
        return values;
    }

    private void audit(IamPrincipal principal, Object before, BusinessIncident after, String action) {
        String beforeText = before == null ? "" : objectMapper.valueToTree(before).toString();
        String afterText = objectMapper.valueToTree(after).toString();
        auditWriter.record(new AuditCommand(requestId(), principal.userId().toString(), "business_incident", after.id().toString(), action,
                "SUCCESS", before == null ? null : objectMapper.valueToTree(before), objectMapper.valueToTree(after),
                objectMapper.createObjectNode(), AuditDigest.sha256(beforeText), AuditDigest.sha256(afterText)));
    }

    private void auditFailure(IamPrincipal principal, String id, String action, RequestHash hash, RuntimeException exception) {
        try {
            writeFailureAuditor.record(requestId(), principal.userId().toString(), "business_incident", id, action,
                    exception instanceof BusinessException business ? business.code() : "WRITE_REJECTED", hash.value());
        } catch (RuntimeException auditException) {
            LOGGER.warn("Failed-write audit unavailable: entityType=business_incident auditFailure={}", auditException.getClass().getSimpleName());
        }
    }

    private void requireActor(IamPrincipal principal, Actor actor) {
        if (!principal.userId().toString().equals(actor.id())) throw new BusinessException(HttpStatus.FORBIDDEN, "ACTOR_MISMATCH");
    }

    private static void requireDistinct(List<UUID> ids, String code) {
        if (new HashSet<>(ids).size() != ids.size()) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code);
    }

    private static List<UUID> canonicalIds(List<UUID> ids) {
        return ids.stream().distinct().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    private static DataScopeResource resource(IncidentCommand command) {
        return new DataScopeResource(command.departmentId(), command.businessGroupId(), command.ownerId());
    }
    private static DataScopeResource resource(Map<String, Object> row) {
        return new DataScopeResource(uuid(row, "department_id"), uuid(row, "business_group_id"), uuid(row, "owner_id"));
    }
    private static Object value(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value != null || row.containsKey(key)) return value;
        return row.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(key)).map(Map.Entry::getValue).findFirst().orElse(null);
    }
    private static String string(Map<String, Object> row, String key) { Object value = value(row, key); return value == null ? null : value.toString(); }
    private static UUID uuid(Map<String, Object> row, String key) { String value = string(row, key); return value == null ? null : UUID.fromString(value); }
    private static String uuidString(UUID value) { return value == null ? null : value.toString(); }
    private static long parseVersion(String version) {
        if (version == null || !version.matches("^(?:0|[1-9][0-9]*)$")) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_VERSION_INVALID");
        }
        try {
            return Long.parseLong(version);
        } catch (NumberFormatException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INCIDENT_VERSION_INVALID");
        }
    }
    private static int intValue(Map<String, Object> row, String key) { return ((Number) value(row, key)).intValue(); }
    private static long longValue(Map<String, Object> row, String key) { return ((Number) value(row, key)).longValue(); }
    private static boolean bool(Map<String, Object> row, String key) { Object value = value(row, key); return value instanceof Boolean b ? b : ((Number) value).intValue() != 0; }
    private static LocalDate date(Map<String, Object> row, String key) { Object value = value(row, key); return value == null ? null : value instanceof LocalDate d ? d : value instanceof Date d ? d.toLocalDate() : LocalDate.parse(value.toString()); }
    private static MoneyCents cents(Map<String, Object> row, String key) { Object value = value(row, key); return value == null ? null : MoneyCents.of(((Number) value).longValue()); }
    private static String blank(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private static String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            Object id = attributes.getRequest().getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (id instanceof String value) return value;
        }
        return "business-incident";
    }

    private record AssociationRetention(Set<UUID> contractIds, Set<UUID> budgetProjectIds) {
    }
}
