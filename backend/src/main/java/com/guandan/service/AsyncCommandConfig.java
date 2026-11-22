package com.guandan.service;

/**
 * 异步命令开关与时间预算；每局创建时固定 asyncEnabled，运行中改配置不影响已有牌局。
 * singleDecisionTimeoutMillis 为单次模型决策预算，阶段 D 网关执行；本地策略即时返回无需超时。
 */
public record AsyncCommandConfig(boolean asyncEnabled, long batchTimeoutMillis, long pollAfterMillis,
                                 long singleDecisionTimeoutMillis) {
    public AsyncCommandConfig(boolean asyncEnabled, long batchTimeoutMillis, long pollAfterMillis) {
        this(asyncEnabled, batchTimeoutMillis, pollAfterMillis, 4_000L);
    }

    public static AsyncCommandConfig syncDefaults() {
        return new AsyncCommandConfig(false, 12_000L, 500L, 4_000L);
    }
}
