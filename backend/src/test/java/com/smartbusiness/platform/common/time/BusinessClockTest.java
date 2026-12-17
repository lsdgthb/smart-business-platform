package com.smartbusiness.platform.common.time;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BusinessClockTest {

    @Test
    void derivesBusinessDateAndYearInShanghaiFromAnInjectedClock() {
        Instant instant = Instant.parse("2026-12-31T16:30:00Z");
        BusinessClock businessClock = new BusinessClock(Clock.fixed(instant, ZoneOffset.UTC));

        assertEquals(instant, businessClock.systemInstant());
        assertEquals(LocalDate.of(2027, 1, 1), businessClock.businessDate());
        assertEquals(2027, businessClock.businessYear());
    }
}
