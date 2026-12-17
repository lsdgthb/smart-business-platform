package com.smartbusiness.platform.common.time;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

public final class BusinessClock {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final Clock clock;

    public BusinessClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public static BusinessClock system() {
        return new BusinessClock(Clock.systemUTC());
    }

    public Instant systemInstant() {
        return clock.instant();
    }

    public LocalDate businessDate() {
        return LocalDate.ofInstant(systemInstant(), BUSINESS_ZONE);
    }

    public int businessYear() {
        return businessDate().getYear();
    }
}
