package com.guandan.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** 测试用可控时钟：只按测试意图推进，不依赖真实等待。 */
final class MutableClock extends Clock {
    private volatile long millis = 1_000_000L;

    void advance(long deltaMillis) {
        millis += deltaMillis;
    }

    @Override public Instant instant() {
        return Instant.ofEpochMilli(millis);
    }

    @Override public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override public long millis() {
        return millis;
    }
}
