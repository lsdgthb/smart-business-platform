package com.smartbusiness.platform.year;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.AuditWriter;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.IdempotencyService;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.common.idempotency.Route;
import com.smartbusiness.platform.dictionary.DictionaryReference;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Owns fiscal-year lifecycle and exposes the real-time write gate used by every future module. */
@Service
public class FiscalYearService {

    public static final String YEAR_MANAGE = "YEAR_MANAGE";
    private static final Route CREATE_ROUTE = new Route("/api/v1/admin/fiscal-years");

    private final JdbcTemplate jdbcTemplate;
    private final AuthorizationGuard authorizationGuard;
    private final List<FiscalYearClosingCheck> closingChecks;
    private final AuditWriter auditWriter;
    private final ObjectMapper objectMapper;
    private final IdempotencyService idempotencyService;

    public FiscalYearService(
            JdbcTemplate jdbcTemplate,
            AuthorizationGuard authorizationGuard,
            List<FiscalYearClosingCheck> closingChecks,
            AuditWriter auditWriter,
            ObjectMapper objectMapper,
            IdempotencyService idempotencyService) {
        this.jdbcTemplate = jdbcTemplate;
        this.authorizationGuard = authorizationGuard;
        this.closingChecks = List.copyOf(closingChecks);
        this.auditWriter = auditWriter;
        this.objectMapper = objectMapper;
        this.idempotencyService = idempotencyService;
    }

    /**
     * Locks the current fiscal-year lifecycle decision with the caller's write transaction. A close
     * takes the incompatible exclusive lock before it runs its checks, so it cannot commit CLOSED
     * between this OPEN decision and the caller's write.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assertWritable(int year) {
        requireActiveTransaction();
        DictionaryReference.requireYear(year);
        requireAllOpen(jdbcTemplate.query("""
                SELECT status
                FROM fiscal_year
                WHERE fiscal_year = ?
                FOR SHARE
                """, (resultSet, rowNum) -> resultSet.getString(1), year));
    }

    /** Locks every existing year to which an effective-dated write applies in this transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assertWritableRange(int effectiveFromYear, Integer effectiveToYear) {
        requireActiveTransaction();
        DictionaryReference.requireYear(effectiveFromYear);
        if (effectiveToYear != null && effectiveToYear < effectiveFromYear) {
            throw new IllegalArgumentException("effectiveToYear must not be before effectiveFromYear");
        }
        List<String> statuses = effectiveToYear == null
                ? jdbcTemplate.query("""
                        SELECT status
                        FROM fiscal_year
                        WHERE fiscal_year >= ?
                        ORDER BY fiscal_year
                        FOR SHARE
                        """, (resultSet, rowNum) -> resultSet.getString(1), effectiveFromYear)
                : jdbcTemplate.query("""
                        SELECT status
                        FROM fiscal_year
                        WHERE fiscal_year BETWEEN ? AND ?
                        ORDER BY fiscal_year
                        FOR SHARE
                        """, (resultSet, rowNum) -> resultSet.getString(1), effectiveFromYear, effectiveToYear);
        requireAllOpen(statuses);
    }

    private void requireActiveTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Fiscal-year writable checks require an active transaction");
        }
    }

    private void requireAllOpen(List<String> statuses) {
        if (statuses.isEmpty() || statuses.stream().anyMatch(status -> FiscalYearStatus.valueOf(status) != FiscalYearStatus.OPEN)) {
            throw notWritable();
        }
    }

    public List<FiscalYear> list() {
        return jdbcTemplate.query("""
                SELECT fiscal_year, status, version
                FROM fiscal_year
                ORDER BY fiscal_year DESC
                """, (resultSet, rowNum) -> new FiscalYear(
                resultSet.getInt("fiscal_year"),
                FiscalYearStatus.valueOf(resultSet.getString("status")),
                resultSet.getLong("version")));
    }

    @Transactional
    public FiscalYear create(int year, Actor actor, IdempotencyKey idempotencyKey, RequestHash requestHash) {
        DictionaryReference.requireYear(year);
        IamPrincipal principal = authorizationGuard.requirePlatformAdministrationWrite(YEAR_MANAGE);
        requireActor(principal, actor);
        return idempotencyService.execute(actor, CREATE_ROUTE, idempotencyKey, requestHash, FiscalYear.class,
                () -> createOne(year, principal));
    }

    @Transactional
    public FiscalYear close(int year, long expectedVersion, Actor actor, IdempotencyKey idempotencyKey, RequestHash requestHash) {
        DictionaryReference.requireYear(year);
        IamPrincipal principal = authorizationGuard.requirePlatformAdministrationWrite(YEAR_MANAGE);
        requireActor(principal, actor);
        return idempotencyService.execute(actor, closeRoute(year), idempotencyKey, requestHash, FiscalYear.class,
                () -> closeOne(year, expectedVersion, principal));
    }

    @Transactional
    public FiscalYear reopen(int year, long expectedVersion, Actor actor, IdempotencyKey idempotencyKey, RequestHash requestHash) {
        DictionaryReference.requireYear(year);
        IamPrincipal principal = authorizationGuard.requirePlatformAdministrationWrite(YEAR_MANAGE);
        requireActor(principal, actor);
        return idempotencyService.execute(actor, reopenRoute(year), idempotencyKey, requestHash, FiscalYear.class,
                () -> reopenOne(year, expectedVersion, principal));
    }

    private FiscalYear createOne(int year, IamPrincipal principal) {
        if (exists(year)) throw new BusinessException(HttpStatus.CONFLICT, "FISCAL_YEAR_EXISTS");
        jdbcTemplate.update("""
                INSERT INTO fiscal_year (fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                VALUES (?, 'OPEN', 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                """, year, principal.userId().toString(), principal.userId().toString());
        FiscalYear result = new FiscalYear(year, FiscalYearStatus.OPEN, 0);
        audit(principal, null, result, "CREATED");
        return result;
    }

    private FiscalYear closeOne(int year, long expectedVersion, IamPrincipal principal) {
        FiscalYear current = lock(year);
        requireExpectedVersion(current, expectedVersion);
        if (current.status() != FiscalYearStatus.OPEN) throw notWritable();
        List<FiscalYearClosingIssue> issues = new ArrayList<>();
        for (FiscalYearClosingCheck check : closingChecks) issues.addAll(check.check(year));
        if (!issues.isEmpty()) throw new FiscalYearClosingBlockedException(issues);
        int updated = jdbcTemplate.update("""
                UPDATE fiscal_year
                SET status = 'CLOSED', version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = ?
                WHERE fiscal_year = ? AND version = ? AND status = 'OPEN'
                """, principal.userId().toString(), year, expectedVersion);
        if (updated != 1) throw new OptimisticLockingFailureException("Fiscal year changed while closing");
        FiscalYear closed = new FiscalYear(year, FiscalYearStatus.CLOSED, expectedVersion + 1);
        audit(principal, current, closed, "CLOSED");
        return closed;
    }

    private FiscalYear reopenOne(int year, long expectedVersion, IamPrincipal principal) {
        FiscalYear current = lock(year);
        requireExpectedVersion(current, expectedVersion);
        if (current.status() != FiscalYearStatus.CLOSED) throw new BusinessException(HttpStatus.CONFLICT, "FISCAL_YEAR_NOT_CLOSED");
        int updated = jdbcTemplate.update("""
                UPDATE fiscal_year
                SET status = 'OPEN', version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = ?
                WHERE fiscal_year = ? AND version = ? AND status = 'CLOSED'
                """, principal.userId().toString(), year, expectedVersion);
        if (updated != 1) throw new OptimisticLockingFailureException("Fiscal year changed while reopening");
        FiscalYear reopened = new FiscalYear(year, FiscalYearStatus.OPEN, expectedVersion + 1);
        audit(principal, current, reopened, "REOPENED");
        return reopened;
    }

    private static Route closeRoute(int year) {
        return new Route("/api/v1/admin/fiscal-years/" + year + "/close");
    }

    private static Route reopenRoute(int year) {
        return new Route("/api/v1/admin/fiscal-years/" + year + "/reopen");
    }

    private static void requireActor(IamPrincipal principal, Actor actor) {
        if (!principal.userId().toString().equals(actor.id())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ACTOR_MISMATCH");
        }
    }

    private boolean exists(int year) {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM fiscal_year WHERE fiscal_year = ?", Integer.class, year);
        return count != null && count > 0;
    }

    private FiscalYear lock(int year) {
        List<FiscalYear> years = jdbcTemplate.query("""
                SELECT fiscal_year, status, version
                FROM fiscal_year
                WHERE fiscal_year = ?
                FOR UPDATE
                """, (resultSet, rowNum) -> new FiscalYear(
                resultSet.getInt("fiscal_year"),
                FiscalYearStatus.valueOf(resultSet.getString("status")),
                resultSet.getLong("version")), year);
        if (years.isEmpty()) {
            throw notWritable();
        }
        return years.getFirst();
    }

    private void requireExpectedVersion(FiscalYear current, long expectedVersion) {
        if (current.version() != expectedVersion) {
            throw new OptimisticLockingFailureException("Fiscal year version does not match");
        }
    }

    private void audit(IamPrincipal principal, FiscalYear before, FiscalYear after, String action) {
        String beforeText = before == null ? "" : before.year() + ":" + before.status() + ":" + before.version();
        String afterText = after.year() + ":" + after.status() + ":" + after.version();
        auditWriter.record(new AuditCommand(
                requestId(),
                principal.userId().toString(),
                "fiscal-year",
                Integer.toString(after.year()),
                action,
                "SUCCESS",
                before == null ? null : objectMapper.valueToTree(before),
                objectMapper.valueToTree(after),
                objectMapper.createObjectNode(),
                AuditDigest.sha256(beforeText),
                AuditDigest.sha256(afterText)));
    }

    private BusinessException notWritable() {
        return new BusinessException(HttpStatus.CONFLICT, "FISCAL_YEAR_NOT_WRITABLE");
    }

    private String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (value instanceof String id) {
                return id;
            }
        }
        return "fiscal-year";
    }
}
