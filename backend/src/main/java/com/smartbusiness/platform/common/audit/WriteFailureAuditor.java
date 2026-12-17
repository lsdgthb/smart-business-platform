package com.smartbusiness.platform.common.audit;

/** Records a redacted failed-write audit event without exposing a request body to callers. */
public interface WriteFailureAuditor {

    void record(
            String requestId,
            String actorId,
            String entityType,
            String entityId,
            String action,
            String errorCode,
            String requestHash);
}
