package com.guandan.service;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** 生产实现：单线程守护定时执行器。任务短小（代次核查/回收扫描），不做网络等待。 */
final class ScheduledWatchdogScheduler implements WatchdogScheduler {

    private final ScheduledExecutorService delegate = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "guandan-watchdog");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void schedule(Runnable task, long delayMillis) {
        delegate.schedule(task, delayMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void scheduleWithFixedDelay(Runnable task, long initialDelayMillis, long periodMillis) {
        delegate.scheduleWithFixedDelay(task, initialDelayMillis, periodMillis, TimeUnit.MILLISECONDS);
    }

    void shutdown() {
        delegate.shutdownNow();
    }
}
