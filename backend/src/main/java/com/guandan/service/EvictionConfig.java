package com.guandan.service;

/** 牌局回收配置：仅回收已结算（FINISHED）且闲置超过 TTL 的局；进行中的局永不回收。 */
public record EvictionConfig(boolean enabled, long finishedTtlMillis, long sweepPeriodMillis) {
    public static EvictionConfig defaults() {
        return new EvictionConfig(true, 600_000L, 300_000L);
    }
}
