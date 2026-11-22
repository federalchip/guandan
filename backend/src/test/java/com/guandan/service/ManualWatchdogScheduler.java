package com.guandan.service;

import java.util.ArrayList;
import java.util.List;

/** 测试用调度器：任务按假时钟到期，advance/runDue 手动触发；无真实线程与等待。 */
final class ManualWatchdogScheduler implements WatchdogScheduler {

    private static final class Task {
        final Runnable runnable;
        final long dueMillis;
        final long periodMillis;   // 0 表示一次性任务

        Task(Runnable runnable, long dueMillis, long periodMillis) {
            this.runnable = runnable;
            this.dueMillis = dueMillis;
            this.periodMillis = periodMillis;
        }
    }

    private final MutableClock clock;
    private final List<Task> tasks = new ArrayList<>();

    ManualWatchdogScheduler(MutableClock clock) {
        this.clock = clock;
    }

    @Override
    public void schedule(Runnable task, long delayMillis) {
        tasks.add(new Task(task, clock.millis() + delayMillis, 0L));
    }

    @Override
    public void scheduleWithFixedDelay(Runnable task, long initialDelayMillis, long periodMillis) {
        tasks.add(new Task(task, clock.millis() + initialDelayMillis, periodMillis));
    }

    /** 推进假时钟并反复运行到期任务（任务运行中新注册的到期任务同样触发）。 */
    void advance(long deltaMillis) {
        clock.advance(deltaMillis);
        runDue();
    }

    void runDue() {
        while (true) {
            Task due = null;
            int dueIndex = -1;
            long now = clock.millis();
            for (int i = 0; i < tasks.size(); i++) {
                Task t = tasks.get(i);
                if (t.dueMillis <= now && (due == null || t.dueMillis < due.dueMillis)) {
                    due = t;
                    dueIndex = i;
                }
            }
            if (due == null) {
                return;
            }
            tasks.remove(dueIndex);
            if (due.periodMillis > 0) {
                tasks.add(new Task(due.runnable, due.dueMillis + due.periodMillis, due.periodMillis));
            }
            due.runnable.run();
        }
    }

    int pendingTaskCount() {
        return tasks.size();
    }
}
