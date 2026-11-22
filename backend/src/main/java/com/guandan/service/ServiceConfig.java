package com.guandan.service;

import com.guandan.bots.RandomLegalPolicy;
import com.guandan.engine.GameEngine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 生产 seam 装配：安全随机游戏 seed、随机合法机器人策略、真实引擎推进。 */
@Configuration
public class ServiceConfig {

    @Bean
    GameSeedSource gameSeedSource() {
        SecureRandom secureRandom = new SecureRandom();
        return secureRandom::nextLong;
    }

    @Bean
    BotPolicy botPolicy() {
        return RandomLegalPolicy::chooseAction;
    }

    @Bean
    ActionAdvancer actionAdvancer() {
        return GameEngine::applyAction;
    }

    @Bean
    AsyncCommandConfig asyncCommandConfig(
            @Value("${guandan.commands.async-enabled:false}") boolean asyncEnabled,
            @Value("${guandan.commands.batch-timeout-ms:12000}") long batchTimeoutMillis,
            @Value("${guandan.commands.poll-after-ms:500}") long pollAfterMillis,
            @Value("${guandan.commands.single-decision-timeout-ms:4000}") long singleDecisionTimeoutMillis) {
        return new AsyncCommandConfig(asyncEnabled, batchTimeoutMillis, pollAfterMillis, singleDecisionTimeoutMillis);
    }

    @Bean
    BotPolicy localFallbackPolicy() {
        return RandomLegalPolicy::chooseAction;
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "shutdown")
    WatchdogScheduler watchdogScheduler() {
        return new ScheduledWatchdogScheduler();
    }

    @Bean(destroyMethod = "shutdown")
    Executor commandExecutor() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(64), new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    @Bean
    EvictionConfig evictionConfig(
            @Value("${guandan.games.sweep-enabled:true}") boolean enabled,
            @Value("${guandan.games.finished-ttl-ms:600000}") long finishedTtlMillis,
            @Value("${guandan.games.sweep-period-ms:300000}") long sweepPeriodMillis) {
        return new EvictionConfig(enabled, finishedTtlMillis, sweepPeriodMillis);
    }
}
