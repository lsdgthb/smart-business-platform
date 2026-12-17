package com.smartbusiness.platform.iam.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.smartbusiness.platform.iam.IamProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Fail-closed credential limiter. A synchronized reservation counts completed failures and
 * in-flight password checks together, caps retained key state, and opportunistically removes
 * only expired windows with no outstanding reservation, without a background thread.
 */
@Component
public final class InMemoryFailureRateLimiter {

    private static final int DEFAULT_MAXIMUM_ENTRIES = 10_000;

    private final Object monitor = new Object();
    private final Map<String, Window> windows = new HashMap<>();
    private final Clock clock;
    private final int maximumEntries;

    @Autowired
    public InMemoryFailureRateLimiter(Clock clock, IamProperties properties) {
        this(clock, properties.getLoginRateLimit().getMaximumEntries());
    }

    public InMemoryFailureRateLimiter(Clock clock) {
        this(clock, DEFAULT_MAXIMUM_ENTRIES);
    }

    public InMemoryFailureRateLimiter(Clock clock, int maximumEntries) {
        if (clock == null || maximumEntries <= 0) {
            throw new IllegalArgumentException("clock and maximumEntries must be configured");
        }
        this.clock = clock;
        this.maximumEntries = maximumEntries;
    }

    public VerificationResult verify(
            String key,
            int maximumAttempts,
            Duration windowDuration,
            BooleanSupplier passwordVerification) {
        if (passwordVerification == null) {
            return VerificationResult.RATE_LIMITED;
        }
        Reservation reservation = reserve(key, maximumAttempts, windowDuration);
        if (reservation == null) {
            return VerificationResult.RATE_LIMITED;
        }
        boolean matched;
        try {
            matched = passwordVerification.getAsBoolean();
        } catch (RuntimeException exception) {
            completeFailure(reservation, maximumAttempts);
            throw exception;
        }
        if (matched) {
            completeSuccess(reservation);
            return VerificationResult.MATCHED;
        }
        completeFailure(reservation, maximumAttempts);
        return VerificationResult.MISMATCH;
    }

    /**
     * Marks a rejection as audited at most once for the matching retained key/window. Capacity
     * rejections have no retained state and intentionally do not create one merely for auditing.
     */
    public boolean markRateLimitRejectionAudited(String key) {
        if (key == null) {
            return false;
        }
        try {
            Instant now = clock.instant();
            synchronized (monitor) {
                removeExpiredLocked(now);
                Window window = windows.get(key);
                if (window == null || window.rateLimitRejectionAudited()) {
                    return false;
                }
                windows.put(key, window.withRateLimitRejectionAudited());
                return true;
            }
        } catch (RuntimeException exception) {
            return false;
        }
    }

    int trackedEntryCount() {
        try {
            synchronized (monitor) {
                removeExpiredLocked(clock.instant());
                return windows.size();
            }
        } catch (RuntimeException exception) {
            return maximumEntries;
        }
    }

    private Reservation reserve(String key, int maximumAttempts, Duration windowDuration) {
        if (key == null || maximumAttempts <= 0 || windowDuration == null
                || windowDuration.isNegative() || windowDuration.isZero()) {
            return null;
        }
        try {
            Instant now = clock.instant();
            synchronized (monitor) {
                removeExpiredLocked(now);
                Window window = windows.get(key);
                if (window == null) {
                    if (windows.size() >= maximumEntries) {
                        return null;
                    }
                    window = new Window(now.plus(windowDuration), 0, 0, false);
                }
                if (window.failedAttempts() + window.inFlightAttempts() >= maximumAttempts) {
                    return null;
                }
                Window reserved = window.withInFlightAttempts(window.inFlightAttempts() + 1);
                windows.put(key, reserved);
                return new Reservation(key, reserved.expiresAt());
            }
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private void completeSuccess(Reservation reservation) {
        synchronized (monitor) {
            Window existing = windows.get(reservation.key());
            if (existing == null || !existing.expiresAt().equals(reservation.expiresAt())) {
                return;
            }
            Window completed = existing.withInFlightAttempts(Math.max(0, existing.inFlightAttempts() - 1));
            if (isRemovableAfterCompletion(completed)) {
                windows.remove(reservation.key());
            } else {
                windows.put(reservation.key(), completed);
            }
        }
    }

    private void completeFailure(Reservation reservation, int maximumAttempts) {
        synchronized (monitor) {
            Window existing = windows.get(reservation.key());
            if (existing == null || !existing.expiresAt().equals(reservation.expiresAt())) {
                return;
            }
            int failures = Math.min(maximumAttempts, existing.failedAttempts() + 1);
            Window completed = new Window(
                    existing.expiresAt(),
                    failures,
                    Math.max(0, existing.inFlightAttempts() - 1),
                    existing.rateLimitRejectionAudited());
            if (isRemovableAfterCompletion(completed)) {
                windows.remove(reservation.key());
            } else {
                windows.put(reservation.key(), completed);
            }
        }
    }

    private boolean isRemovableAfterCompletion(Window window) {
        return window.inFlightAttempts() == 0 && (window.isEmpty() || window.expired(clock.instant()));
    }

    private void removeExpiredLocked(Instant now) {
        windows.entrySet().removeIf(entry -> entry.getValue().inFlightAttempts() == 0
                && entry.getValue().expired(now));
    }

    public enum VerificationResult {
        MATCHED,
        MISMATCH,
        RATE_LIMITED
    }

    private record Reservation(String key, Instant expiresAt) {
    }

    private record Window(
            Instant expiresAt,
            int failedAttempts,
            int inFlightAttempts,
            boolean rateLimitRejectionAudited) {
        boolean expired(Instant now) {
            return !now.isBefore(expiresAt);
        }

        boolean isEmpty() {
            return failedAttempts == 0 && inFlightAttempts == 0;
        }

        Window withInFlightAttempts(int value) {
            return new Window(expiresAt, failedAttempts, value, rateLimitRejectionAudited);
        }

        Window withRateLimitRejectionAudited() {
            return new Window(expiresAt, failedAttempts, inFlightAttempts, true);
        }
    }
}
