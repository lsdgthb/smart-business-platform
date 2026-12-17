package com.smartbusiness.platform.iam.authorization;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;

/** Makes {@link RequirePermission} a real server-side guard rather than documentation metadata. */
@Aspect
@Component
public final class PermissionEnforcementAspect {

    private final AuthorizationGuard authorizationGuard;

    public PermissionEnforcementAspect(AuthorizationGuard authorizationGuard) {
        this.authorizationGuard = authorizationGuard;
    }

    @Around("@annotation(requirePermission)")
    public Object enforceMethodPermission(ProceedingJoinPoint joinPoint, RequirePermission requirePermission) throws Throwable {
        authorizationGuard.requirePermission(requirePermission.value());
        return joinPoint.proceed();
    }

    @Around("@within(com.smartbusiness.platform.iam.authorization.RequirePermission)")
    public Object enforceTypePermission(ProceedingJoinPoint joinPoint) throws Throwable {
        RequirePermission annotation = AnnotationUtils.findAnnotation(joinPoint.getTarget().getClass(), RequirePermission.class);
        if (annotation != null) {
            authorizationGuard.requirePermission(annotation.value());
        }
        return joinPoint.proceed();
    }
}
