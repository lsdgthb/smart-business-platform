package com.smartbusiness.platform.common.api;

import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.contract.application.ContractOptimisticLockException;
import com.smartbusiness.platform.contract.application.ContractReferencedException;
import com.smartbusiness.platform.year.FiscalYearClosingBlockedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Converts expected and unexpected HTTP failures into safe RFC 9457 responses.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final String VALIDATION_DETAIL = "One or more request fields are invalid.";
    private static final String MALFORMED_REQUEST_DETAIL = "The request body could not be read.";
    private static final String MISSING_REQUIRED_HEADER_DETAIL = "A required request header is missing.";
    private static final String AUTH_REQUIRED_DETAIL = "Authentication is required to access this resource.";
    private static final String ACCESS_DENIED_DETAIL = "You are not permitted to access this resource.";
    private static final String OPTIMISTIC_LOCK_DETAIL = "The resource was changed by another request.";
    private static final String BUSINESS_DETAIL = "The request violates a business rule.";
    private static final String INTERNAL_ERROR_DETAIL = "An unexpected error occurred.";

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiProblem> handleBindException(
            BindException exception,
            HttpServletRequest request) {
        List<ApiProblem.FieldError> fieldErrors = toFieldErrors(exception.getBindingResult());
        return validationProblem(request, fieldErrors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiProblem> handleConstraintViolation(
            ConstraintViolationException exception,
            HttpServletRequest request) {
        List<ApiProblem.FieldError> fieldErrors = exception.getConstraintViolations().stream()
                .map(violation -> new ApiProblem.FieldError(
                        leafField(violation.getPropertyPath().toString()),
                        violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName(),
                        VALIDATION_DETAIL))
                .toList();
        return validationProblem(request, fieldErrors);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiProblem> handleMalformedRequest(
            HttpMessageNotReadableException exception,
            HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", request, MALFORMED_REQUEST_DETAIL);
    }

    @ExceptionHandler(TypeMismatchException.class)
    public ResponseEntity<ApiProblem> handleTypeMismatch(TypeMismatchException exception, HttpServletRequest request) {
        String field = exception instanceof MethodArgumentTypeMismatchException mismatch
                ? mismatch.getName()
                : "request";
        return validationProblem(request, List.of(new ApiProblem.FieldError(field, "TYPE_MISMATCH", VALIDATION_DETAIL)));
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiProblem> handleMissingRequiredHeader(
            MissingRequestHeaderException exception,
            HttpServletRequest request) {
        return problem(HttpStatus.BAD_REQUEST, "MISSING_REQUIRED_HEADER", request, MISSING_REQUIRED_HEADER_DETAIL);
    }

    @ExceptionHandler(ServletRequestBindingException.class)
    public ResponseEntity<ApiProblem> handleRequestBinding(
            ServletRequestBindingException exception,
            HttpServletRequest request) {
        return validationProblem(request, List.of(new ApiProblem.FieldError("request", "BINDING_FAILED", VALIDATION_DETAIL)));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiProblem> handleMethodValidation(
            HandlerMethodValidationException exception,
            HttpServletRequest request) {
        return validationProblem(request, List.of(new ApiProblem.FieldError("request", "VALIDATION_FAILED", VALIDATION_DETAIL)));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiProblem> handleIllegalArgument(IllegalArgumentException exception, HttpServletRequest request) {
        return validationProblem(request, List.of(new ApiProblem.FieldError("request", "INVALID_VALUE", VALIDATION_DETAIL)));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiProblem> handleAuthentication(
            AuthenticationException exception,
            HttpServletRequest request) {
        return problem(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", request, AUTH_REQUIRED_DETAIL);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiProblem> handleAccessDenied(
            AccessDeniedException exception,
            HttpServletRequest request) {
        return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", request, ACCESS_DENIED_DETAIL);
    }

    @ExceptionHandler(ContractOptimisticLockException.class)
    public ResponseEntity<ApiProblem> handleContractOptimisticLock(
            ContractOptimisticLockException exception,
            HttpServletRequest request) {
        ApiProblem body = ApiProblem.of(HttpStatus.CONFLICT, "OPTIMISTIC_LOCK_CONFLICT", requestId(request), OPTIMISTIC_LOCK_DETAIL)
                .withCurrentSnapshot(exception.currentSnapshot());
        return response(HttpStatus.CONFLICT, body);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiProblem> handleOptimisticLock(
            OptimisticLockingFailureException exception,
            HttpServletRequest request) {
        return problem(HttpStatus.CONFLICT, "OPTIMISTIC_LOCK_CONFLICT", request, OPTIMISTIC_LOCK_DETAIL);
    }

    @ExceptionHandler(ContractReferencedException.class)
    public ResponseEntity<ApiProblem> handleContractReferenced(
            ContractReferencedException exception,
            HttpServletRequest request) {
        ApiProblem body = ApiProblem.of(HttpStatus.CONFLICT, "CONTRACT_REFERENCED", requestId(request), BUSINESS_DETAIL)
                .withImpactSummary(exception.impactSummary());
        return response(HttpStatus.CONFLICT, body);
    }

    @ExceptionHandler(FiscalYearClosingBlockedException.class)
    public ResponseEntity<ApiProblem> handleFiscalYearClosingBlocked(
            FiscalYearClosingBlockedException exception,
            HttpServletRequest request) {
        ApiProblem body = ApiProblem.of(HttpStatus.CONFLICT, "FISCAL_YEAR_CLOSE_BLOCKED", requestId(request), BUSINESS_DETAIL)
                .withClosingIssues(exception.issues());
        return response(HttpStatus.CONFLICT, body);
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiProblem> handleBusiness(BusinessException exception, HttpServletRequest request) {
        return problem(exception.status(), exception.code(), request, BUSINESS_DETAIL);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiProblem> handleUnexpected(Exception exception, HttpServletRequest request) {
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", request, INTERNAL_ERROR_DETAIL);
    }

    private ResponseEntity<ApiProblem> problem(
            org.springframework.http.HttpStatusCode status,
            String code,
            HttpServletRequest request,
            String detail) {
        return response(status, ApiProblem.of(status, code, requestId(request), detail));
    }

    private ResponseEntity<ApiProblem> response(org.springframework.http.HttpStatusCode status, ApiProblem body) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }

    private ResponseEntity<ApiProblem> validationProblem(
            HttpServletRequest request,
            List<ApiProblem.FieldError> fieldErrors) {
        ApiProblem body = ApiProblem.of(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", requestId(request), VALIDATION_DETAIL)
                .withFieldErrors(fieldErrors);
        return response(HttpStatus.UNPROCESSABLE_ENTITY, body);
    }

    private List<ApiProblem.FieldError> toFieldErrors(BindingResult bindingResult) {
        return bindingResult.getFieldErrors().stream()
                .map(this::toFieldError)
                .toList();
    }

    private ApiProblem.FieldError toFieldError(FieldError error) {
        return new ApiProblem.FieldError(error.getField(), error.getCode(), VALIDATION_DETAIL);
    }

    private String requestId(HttpServletRequest request) {
        Object requestId = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
        return requestId instanceof String value ? value : UUID.randomUUID().toString();
    }

    private String leafField(String propertyPath) {
        int separator = propertyPath.lastIndexOf('.');
        return separator >= 0 ? propertyPath.substring(separator + 1) : propertyPath;
    }
}
