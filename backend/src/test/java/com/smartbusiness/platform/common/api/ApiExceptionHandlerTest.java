package com.smartbusiness.platform.common.api;

import java.util.List;

import com.smartbusiness.platform.year.FiscalYearClosingBlockedException;
import com.smartbusiness.platform.year.FiscalYearClosingIssue;
import jakarta.servlet.DispatcherType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.MDC;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = ApiExceptionHandlerTest.ValidationTestController.class,
        excludeAutoConfiguration = SecurityAutoConfiguration.class)
@Import({ApiExceptionHandler.class, RequestIdFilter.class, ApiExceptionHandlerTest.ValidationTestController.class})
class ApiExceptionHandlerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void returnsProblemDetailWithRequestIdAndFieldErrors() throws Exception {
        mockMvc.perform(post("/api/v1/test-validation")
                        .header(RequestIdFilter.REQUEST_ID_HEADER, "request-123")
                        .contentType("application/json")
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(header().string(RequestIdFilter.REQUEST_ID_HEADER, "request-123"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.requestId").value("request-123"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("name"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("NotBlank"));
    }

    @Test
    void replacesUnsafeRequestIdWithUuid() throws Exception {
        mockMvc.perform(get("/api/v1/test-ok")
                        .header(RequestIdFilter.REQUEST_ID_HEADER, "unsafe request id"))
                .andExpect(status().isOk())
                .andExpect(header().string(RequestIdFilter.REQUEST_ID_HEADER,
                        matchesPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")));
    }

    @Test
    void rejectsLineBreaksInRequestId() {
        String unsafeRequestId = "request-id\r\nInjected: true";
        String resolvedRequestId = RequestIdFilter.resolveRequestId(unsafeRequestId);

        assertNotEquals(unsafeRequestId, resolvedRequestId);
        assertTrue(resolvedRequestId.matches(
                "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));
    }

    @Test
    void returnsClientProblemsForMalformedAndInvalidRequests() throws Exception {
        mockMvc.perform(post("/api/v1/test-validation")
                        .contentType("application/json")
                        .content("{\"name\":"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());

        mockMvc.perform(get("/api/v1/test-type-mismatch").param("count", "not-a-number"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("count"));

        mockMvc.perform(get("/api/v1/test-parameter-validation").param("page", "0"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors").isNotEmpty());
    }

    @Test
    void mapsMissingRequiredHeaderToBadRequestWithoutChangingValidationClassifications() throws Exception {
        mockMvc.perform(post("/api/v1/test-required-header")
                        .header(RequestIdFilter.REQUEST_ID_HEADER, "header-request-123"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(header().string(RequestIdFilter.REQUEST_ID_HEADER, "header-request-123"))
                .andExpect(jsonPath("$.code").value("MISSING_REQUIRED_HEADER"))
                .andExpect(jsonPath("$.requestId").value("header-request-123"));
    }

    @Test
    void reusesRequestIdAcrossAsyncAndErrorDispatchesAndCleansMdc() throws Exception {
        RequestIdFilter filter = new RequestIdFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/test-ok");
        MockHttpServletResponse response = new MockHttpServletResponse();
        request.addHeader(RequestIdFilter.REQUEST_ID_HEADER, "ignored-header-id");
        request.setAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE, "preserved-request-id");
        request.setDispatcherType(DispatcherType.ASYNC);

        filter.doFilter(request, response, (asyncRequest, asyncResponse) ->
                assertEquals("preserved-request-id", MDC.get(RequestIdFilter.MDC_REQUEST_ID)));
        assertEquals("preserved-request-id", response.getHeader(RequestIdFilter.REQUEST_ID_HEADER));
        assertNull(MDC.get(RequestIdFilter.MDC_REQUEST_ID));

        request.setDispatcherType(DispatcherType.REQUEST);
        filter.doFilter(request, response, (outerRequest, outerResponse) -> {
            assertEquals("preserved-request-id", MDC.get(RequestIdFilter.MDC_REQUEST_ID));
            request.setDispatcherType(DispatcherType.ERROR);
            filter.doFilter(request, response, (errorRequest, errorResponse) ->
                    assertEquals("preserved-request-id", MDC.get(RequestIdFilter.MDC_REQUEST_ID)));
            assertEquals("preserved-request-id", MDC.get(RequestIdFilter.MDC_REQUEST_ID));
        });
        assertNull(MDC.get(RequestIdFilter.MDC_REQUEST_ID));
    }

    @Test
    void returnsStableAndSafeProblemsForExpectedFailures() throws Exception {
        assertProblem("/api/v1/test-auth", HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED");
        assertProblem("/api/v1/test-forbidden", HttpStatus.FORBIDDEN.value(), "FORBIDDEN");
        assertProblem("/api/v1/test-conflict", HttpStatus.CONFLICT.value(), "OPTIMISTIC_LOCK_CONFLICT");
        assertProblem("/api/v1/test-business", HttpStatus.BAD_REQUEST.value(), "BUSINESS_RULE_VIOLATION");
        assertProblem("/api/v1/test-unexpected", HttpStatus.INTERNAL_SERVER_ERROR.value(), "INTERNAL_ERROR");
    }

    @Test
    void returnsStructuredClosingIssuesWithProblemResponseMetadata() throws Exception {
        mockMvc.perform(get("/api/v1/test-fiscal-close")
                        .header(RequestIdFilter.REQUEST_ID_HEADER, "close-request-123"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(header().string(RequestIdFilter.REQUEST_ID_HEADER, "close-request-123"))
                .andExpect(jsonPath("$.code").value("FISCAL_YEAR_CLOSE_BLOCKED"))
                .andExpect(jsonPath("$.requestId").value("close-request-123"))
                .andExpect(jsonPath("$.closingIssues[0].code").value("BUDGET_QUARTER_TOTAL_MISMATCH"))
                .andExpect(jsonPath("$.closingIssues[0].reference").value("project-123"));
    }

    private void assertProblem(String path, int expectedStatus, String expectedCode) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().is(expectedStatus))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value(expectedCode))
                .andExpect(jsonPath("$.requestId").isNotEmpty())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("sensitive internal detail"))));
    }

    @RestController
    @RequestMapping("/api/v1")
    static class ValidationTestController {

        @PostMapping("/test-validation")
        void validate(@Valid @RequestBody TestPayload payload) {
        }

        @PostMapping("/test-required-header")
        void requiredHeader(@RequestHeader("Idempotency-Key") String idempotencyKey) {
        }

        @GetMapping("/test-ok")
        void ok() {
        }

        @GetMapping("/test-type-mismatch")
        void typeMismatch(@RequestParam int count) {
        }

        @GetMapping("/test-parameter-validation")
        void parameterValidation(@RequestParam @Min(1) int page) {
        }

        @GetMapping("/test-auth")
        void authenticationRequired() {
            throw new InsufficientAuthenticationException("sensitive internal detail");
        }

        @GetMapping("/test-forbidden")
        void accessDenied() {
            throw new AccessDeniedException("sensitive internal detail");
        }

        @GetMapping("/test-conflict")
        void optimisticLockConflict() {
            throw new OptimisticLockingFailureException("sensitive internal detail");
        }

        @GetMapping("/test-business")
        void businessRuleViolation() {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "BUSINESS_RULE_VIOLATION");
        }

        @GetMapping("/test-fiscal-close")
        void fiscalYearCloseBlocked() {
            throw new FiscalYearClosingBlockedException(List.of(new FiscalYearClosingIssue(
                    "BUDGET_QUARTER_TOTAL_MISMATCH", "Quarterly inputs differ.", "project-123")));
        }

        @GetMapping("/test-unexpected")
        void unexpectedFailure() {
            throw new IllegalStateException("sensitive internal detail");
        }
    }

    record TestPayload(@NotBlank String name) {
    }
}
