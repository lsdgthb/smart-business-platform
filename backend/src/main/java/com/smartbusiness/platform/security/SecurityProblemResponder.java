package com.smartbusiness.platform.security;

import java.io.IOException;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.api.ApiProblem;
import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/** Writes security-filter failures in the platform's RFC 9457 representation. */
@Component
public final class SecurityProblemResponder {

    private final ObjectMapper objectMapper;
    private final SecurityAuditService auditService;

    public SecurityProblemResponder(ObjectMapper objectMapper, SecurityAuditService auditService) {
        this.objectMapper = objectMapper;
        this.auditService = auditService;
    }

    public void authenticationRequired(HttpServletRequest request, HttpServletResponse response) throws IOException {
        auditQuietly(request, "anonymous", "AUTH_REQUIRED", "DENIED");
        write(request, response, HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication is required to access this resource.");
    }

    public void forbidden(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String actor = request.getUserPrincipal() == null ? "anonymous" : "authenticated";
        auditQuietly(request, actor, "FORBIDDEN", "DENIED");
        write(request, response, HttpStatus.FORBIDDEN, "FORBIDDEN", "You are not permitted to access this resource.");
    }

    private void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String code, String detail)
            throws IOException {
        String requestId = requestId(request);
        ApiProblem problem = ApiProblem.of(status, code, requestId, detail);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader(RequestIdFilter.REQUEST_ID_HEADER, requestId);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private void auditQuietly(HttpServletRequest request, String actor, String action, String outcome) {
        try {
            auditService.record(requestId(request), actor, actor, action, outcome);
        } catch (RuntimeException ignored) {
            // Security denial must retain its safe public boundary if an audit sink is temporarily unavailable.
        }
    }

    private String requestId(HttpServletRequest request) {
        Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
        return value instanceof String id ? id : UUID.randomUUID().toString();
    }
}
