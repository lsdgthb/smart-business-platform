package com.smartbusiness.platform.iam.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryFailureRateLimiterTest {

    @Test
    void atomicallyReservesAtMostMaximumPasswordChecksDuringConcurrentFailures() throws Exception {
        int maximumAttempts = 3;
        InMemoryFailureRateLimiter limiter = new InMemoryFailureRateLimiter(
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC));
        AtomicInteger passwordChecks = new AtomicInteger();
        CountDownLatch verificationStarted = new CountDownLatch(maximumAttempts);
        CountDownLatch releaseVerification = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(12)) {
            List<Future<InMemoryFailureRateLimiter.VerificationResult>> futures = new ArrayList<>();
            for (int index = 0; index < 12; index++) {
                futures.add(executor.submit(() -> limiter.verify("login:manager", maximumAttempts, Duration.ofMinutes(5), () -> {
                    passwordChecks.incrementAndGet();
                    verificationStarted.countDown();
                    await(releaseVerification);
                    return false;
                })));
            }

            boolean allReservedChecksStarted = verificationStarted.await(5, TimeUnit.SECONDS);
            releaseVerification.countDown();
            assertTrue(allReservedChecksStarted);
            int rateLimited = 0;
            for (Future<InMemoryFailureRateLimiter.VerificationResult> future : futures) {
                if (future.get(5, TimeUnit.SECONDS) == InMemoryFailureRateLimiter.VerificationResult.RATE_LIMITED) {
                    rateLimited++;
                }
            }

            assertEquals(maximumAttempts, passwordChecks.get());
            assertEquals(12 - maximumAttempts, rateLimited);
        }
    }

    @Test
    void successfulVerificationReleasesOnlyItsOwnReservation() {
        InMemoryFailureRateLimiter limiter = new InMemoryFailureRateLimiter(
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC));

        assertEquals(InMemoryFailureRateLimiter.VerificationResult.MISMATCH,
                limiter.verify("edit-grant:user", 2, Duration.ofMinutes(5), () -> false));
        assertEquals(InMemoryFailureRateLimiter.VerificationResult.MATCHED,
                limiter.verify("edit-grant:user", 2, Duration.ofMinutes(5), () -> true));
        assertEquals(InMemoryFailureRateLimiter.VerificationResult.MISMATCH,
                limiter.verify("edit-grant:user", 2, Duration.ofMinutes(5), () -> false));
        assertEquals(InMemoryFailureRateLimiter.VerificationResult.RATE_LIMITED,
                limiter.verify("edit-grant:user", 2, Duration.ofMinutes(5), () -> true));
    }

    @Test
    void capsUniqueKeyStateRejectsWithoutPasswordWorkAndReclaimsExpiredWindows() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-08T00:00:00Z"));
        InMemoryFailureRateLimiter limiter = new InMemoryFailureRateLimiter(clock, 2);
        AtomicInteger deniedPasswordChecks = new AtomicInteger();

        assertEquals(InMemoryFailureRateLimiter.VerificationResult.MISMATCH,
                limiter.verify("login:user-1", 1, Duration.ofMinutes(5), () -> false));
        assertEquals(InMemoryFailureRateLimiter.VerificationResult.MISMATCH,
                limiter.verify("login:user-2", 1, Duration.ofMinutes(5), () -> false));
        assertEquals(InMemoryFailureRateLimiter.VerificationResult.RATE_LIMITED,
                limiter.verify("login:user-3", 1, Duration.ofMinutes(5), () -> {
                    deniedPasswordChecks.incrementAndGet();
                    return false;
                }));
        assertEquals(0, deniedPasswordChecks.get());
        assertEquals(2, limiter.trackedEntryCount());

        clock.advance(Duration.ofMinutes(5));
        assertEquals(InMemoryFailureRateLimiter.VerificationResult.MISMATCH,
                limiter.verify("login:user-3", 1, Duration.ofMinutes(5), () -> false));
        assertEquals(1, limiter.trackedEntryCount());
    }

    @Test
    void capsConcurrentUniqueKeysBeforePasswordChecksBegin() throws Exception {
        int maximumEntries = 3;
        InMemoryFailureRateLimiter limiter = new InMemoryFailureRateLimiter(
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC), maximumEntries);
        AtomicInteger passwordChecks = new AtomicInteger();
        CountDownLatch verificationStarted = new CountDownLatch(maximumEntries);
        CountDownLatch releaseVerification = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(12)) {
            List<Future<InMemoryFailureRateLimiter.VerificationResult>> futures = new ArrayList<>();
            for (int index = 0; index < 12; index++) {
                int keyIndex = index;
                futures.add(executor.submit(() -> limiter.verify(
                        "login:unique-user-" + keyIndex,
                        1,
                        Duration.ofMinutes(5),
                        () -> {
                            passwordChecks.incrementAndGet();
                            verificationStarted.countDown();
                            await(releaseVerification);
                            return false;
                        })));
            }

            boolean allReservedChecksStarted = verificationStarted.await(5, TimeUnit.SECONDS);
            releaseVerification.countDown();
            assertTrue(allReservedChecksStarted);
            int rateLimited = 0;
            for (Future<InMemoryFailureRateLimiter.VerificationResult> future : futures) {
                if (future.get(5, TimeUnit.SECONDS) == InMemoryFailureRateLimiter.VerificationResult.RATE_LIMITED) {
                    rateLimited++;
                }
            }

            assertEquals(maximumEntries, passwordChecks.get());
            assertEquals(12 - maximumEntries, rateLimited);
            assertEquals(maximumEntries, limiter.trackedEntryCount());
        }
    }

    @Test
    void expiredInFlightReservationsRetainCapacityUntilVerificationCompletes() throws Exception {
        int maximumEntries = 3;
        MutableClock clock = new MutableClock(Instant.parse("2026-12-08T00:00:00Z"));
        InMemoryFailureRateLimiter limiter = new InMemoryFailureRateLimiter(clock, maximumEntries);
        CountDownLatch verificationStarted = new CountDownLatch(maximumEntries);
        CountDownLatch releaseVerification = new CountDownLatch(1);
        AtomicInteger postExpiryPasswordChecks = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(maximumEntries)) {
            List<Future<InMemoryFailureRateLimiter.VerificationResult>> inFlight = new ArrayList<>();
            for (int index = 0; index < maximumEntries; index++) {
                int keyIndex = index;
                inFlight.add(executor.submit(() -> limiter.verify(
                        "login:in-flight-user-" + keyIndex,
                        1,
                        Duration.ofMinutes(5),
                        () -> {
                            verificationStarted.countDown();
                            await(releaseVerification);
                            return false;
                        })));
            }

            boolean allReservationsStarted = verificationStarted.await(5, TimeUnit.SECONDS);
            clock.advance(Duration.ofMinutes(5));
            try {
                assertTrue(allReservationsStarted);
                for (int index = 0; index < maximumEntries; index++) {
                    assertEquals(InMemoryFailureRateLimiter.VerificationResult.RATE_LIMITED,
                            limiter.verify("login:after-expiry-" + index, 1, Duration.ofMinutes(5), () -> {
                                postExpiryPasswordChecks.incrementAndGet();
                                return false;
                            }));
                }
                assertEquals(0, postExpiryPasswordChecks.get());
                assertEquals(maximumEntries, limiter.trackedEntryCount());
            } finally {
                releaseVerification.countDown();
            }

            for (Future<InMemoryFailureRateLimiter.VerificationResult> future : inFlight) {
                assertEquals(InMemoryFailureRateLimiter.VerificationResult.MISMATCH, future.get(5, TimeUnit.SECONDS));
            }
            assertEquals(0, limiter.trackedEntryCount());
            assertEquals(InMemoryFailureRateLimiter.VerificationResult.MATCHED,
                    limiter.verify("login:after-completion", 1, Duration.ofMinutes(5), () -> true));
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for password verification");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for password verification", exception);
        }
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advance(Duration duration) {
            current.updateAndGet(now -> now.plus(duration));
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
