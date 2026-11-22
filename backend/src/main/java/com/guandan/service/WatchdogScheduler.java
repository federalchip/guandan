package com.guandan.service;

/** 看门狗与回收调度的注入 seam：生产用单线程定时执行器，测试用假时钟手动触发。 */
public interface WatchdogScheduler {
    void schedule(Runnable task, long delayMillis);

    void scheduleWithFixedDelay(Runnable task, long initialDelayMillis, long periodMillis);
}
