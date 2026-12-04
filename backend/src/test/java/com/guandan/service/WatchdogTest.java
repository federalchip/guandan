package com.guandan.service;

import com.guandan.api.dto.ActionRequest;
import com.guandan.api.dto.CommandRequest;
import com.guandan.api.dto.CommandResponse;
import com.guandan.api.dto.CreatedGame;
import com.guandan.api.dto.LegalActionsResponse;
import com.guandan.api.dto.MoveView;
import com.guandan.bots.RandomLegalPolicy;
import com.guandan.domain.model.Action;
import com.guandan.domain.model.GameRuleException;
import com.guandan.domain.model.PlayerView;
import com.guandan.engine.GameEngine;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 看门狗确定性测试：假时钟 + 手动调度器 + 闸门阻塞策略，不依赖真实等待。 */
class WatchdogTest {

    private static final long SEED = 42L;
    private static final long BATCH_TIMEOUT = 5_000L;

    private final MutableClock clock = new MutableClock();
    private final ManualWatchdogScheduler scheduler = new ManualWatchdogScheduler(clock);
    private final ManualExecutor executor = new ManualExecutor();

    static final class ManualExecutor implements Executor {
        final Deque<Runnable> queue = new ArrayDeque<>();
        @Override public void execute(Runnable command) { queue.add(command); }
        void drain() { Runnable r; while ((r = queue.poll()) != null) r.run(); }
    }

    /** 策略悬挂在闸门上模拟卡住的模型调用；释放后恢复正常选择。 */
    static final class BlockingPolicy implements BotPolicy {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        @Override public Action chooseAction(PlayerView view, List<Action> legal, SplittableRandom rng) {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", e);
            }
            return RandomLegalPolicy.chooseAction(view, legal, rng);
        }
    }

    private GameService service(InMemoryGameStore store, BotPolicy primary, BotPolicy fallback) {
        return new GameService(store, () -> SEED, primary, GameEngine::applyAction, executor,
                new AsyncCommandConfig(true, BATCH_TIMEOUT, 500L), fallback, clock, scheduler,
                EvictionConfig.defaults());
    }

    private static MoveView firstSingle(LegalActionsResponse la) {
        return la.moves().stream().filter(m -> "SINGLE".equals(m.kind())).findFirst().orElseThrow();
    }

    private static CommandRequest playCommand(long version, MoveView mv) {
        return new CommandRequest(UUID.randomUUID().toString(), version,
                new ActionRequest("PLAY", mv.cardIds(), mv.interpretationKey()));
    }

    @Test
    void test_watchdog_recomputes_locally_after_deadline_and_rejects_late_worker() throws Exception {
        InMemoryGameStore store = new InMemoryGameStore();
        BlockingPolicy blocking = new BlockingPolicy();
        GameService svc = service(store, blocking, RandomLegalPolicy::chooseAction);
        CreatedGame g = svc.createGame();
        CommandRequest cmd = playCommand(g.state().version(),
                firstSingle(svc.legalActions(g.gameId(), g.sessionToken())));

        CommandOutcome.Pending pending = assertInstanceOf(CommandOutcome.Pending.class,
                svc.submitCommand(g.gameId(), g.sessionToken(), cmd));
        assertEquals(cmd.requestId(), pending.requestId());
        assertEquals(1, scheduler.pendingTaskCount(), "登记时恰调度一个看门狗任务");

        Thread worker = new Thread(executor::drain, "worker-under-test");
        worker.start();
        assertTrue(blocking.entered.await(5, TimeUnit.SECONDS), "工作线程应进入悬挂的策略调用");

        // 处理中：旧快照保持、processing_request_id 在位、查询与动作路由 GAME_BUSY
        assertEquals(0L, store.get(g.gameId()).state.version());
        assertEquals(cmd.requestId(), svc.getGame(g.gameId(), g.sessionToken()).processingRequestId());
        assertEquals("GAME_BUSY", assertThrows(GameRuleException.class,
                () -> svc.legalActions(g.gameId(), g.sessionToken())).code());

        scheduler.advance(BATCH_TIMEOUT + 1);   // 看门狗触发：本地策略从未提交起点重算并提交

        CommandOutcome.Completed completed = assertInstanceOf(CommandOutcome.Completed.class,
                svc.commandStatus(g.gameId(), g.sessionToken(), cmd.requestId()));
        CommandResponse cr = completed.response();
        assertEquals(1L, cr.acceptedVersion());
        assertTrue(cr.state().version() > 0L, "看门狗已用本地策略完成整批");
        assertNull(store.get(g.gameId()).currentJob, "提交后释放任务占位");

        // 释放旧工作线程：其迟到提交必须被代次核对拒绝
        long committedVersion = cr.state().version();
        int committedEvents = cr.events().size();
        blocking.release.countDown();
        worker.join(10_000);
        assertFalse(worker.isAlive(), "旧工作线程应已退出");
        assertEquals(committedVersion, store.get(g.gameId()).state.version(), "迟到批次不得覆盖看门狗结果");
        assertEquals(committedEvents, store.get(g.gameId()).events.size(), "迟到批次不得追加事件");
        assertEquals(committedVersion, assertInstanceOf(CommandOutcome.Completed.class,
                svc.commandStatus(g.gameId(), g.sessionToken(), cmd.requestId()))
                .response().state().version(), "同 ID 终态仍是看门狗收据");
    }

    @Test
    void test_watchdog_ignores_job_completed_before_deadline() {
        InMemoryGameStore store = new InMemoryGameStore();
        GameService svc = service(store, RandomLegalPolicy::chooseAction, RandomLegalPolicy::chooseAction);
        CreatedGame g = svc.createGame();
        CommandRequest cmd = playCommand(g.state().version(),
                firstSingle(svc.legalActions(g.gameId(), g.sessionToken())));
        svc.submitCommand(g.gameId(), g.sessionToken(), cmd);
        executor.drain();   // 截止前完成

        CommandOutcome.Completed before = assertInstanceOf(CommandOutcome.Completed.class,
                svc.commandStatus(g.gameId(), g.sessionToken(), cmd.requestId()));
        long version = before.response().state().version();
        int events = before.response().events().size();

        scheduler.advance(BATCH_TIMEOUT + 1);   // 看门狗到期：任务已终态，必须 no-op

        assertEquals(version, store.get(g.gameId()).state.version(), "不重放已完成批次");
        assertEquals(events, store.get(g.gameId()).events.size());
        assertEquals(1, store.get(g.gameId()).idempotency.size(), "不产生第二条收据");
    }

    @Test
    void test_worker_error_marks_failed_instead_of_stuck() {
        InMemoryGameStore store = new InMemoryGameStore();
        BotPolicy errorPolicy = (view, legal, rng) -> { throw new AssertionError("bot boom"); };
        GameService svc = service(store, errorPolicy, RandomLegalPolicy::chooseAction);
        CreatedGame g = svc.createGame();
        CommandRequest cmd = playCommand(g.state().version(),
                firstSingle(svc.legalActions(g.gameId(), g.sessionToken())));
        svc.submitCommand(g.gameId(), g.sessionToken(), cmd);

        executor.drain();

        assertEquals("INTERNAL_ERROR", assertInstanceOf(CommandOutcome.Failed.class,
                svc.commandStatus(g.gameId(), g.sessionToken(), cmd.requestId())).code());
        GameRecord rec = store.get(g.gameId());
        assertEquals(0L, rec.state.version(), "失败整批回滚");
        assertNull(rec.currentJob, "Error 逃逸不再留永久 PENDING");

        scheduler.advance(BATCH_TIMEOUT + 1);   // 对已终态命令的看门狗任务 no-op
        assertEquals(0L, store.get(g.gameId()).state.version());
    }

    @Test
    void test_game_stays_busy_while_watchdog_recomputes() throws Exception {
        InMemoryGameStore store = new InMemoryGameStore();
        BlockingPolicy blockingPrimary = new BlockingPolicy();
        BlockingPolicy blockingFallback = new BlockingPolicy();
        GameService svc = service(store, blockingPrimary, blockingFallback);
        CreatedGame g = svc.createGame();
        MoveView single = firstSingle(svc.legalActions(g.gameId(), g.sessionToken()));
        CommandRequest cmd = playCommand(g.state().version(), single);
        svc.submitCommand(g.gameId(), g.sessionToken(), cmd);

        Thread worker = new Thread(executor::drain, "worker-under-test");
        worker.start();
        assertTrue(blockingPrimary.entered.await(5, TimeUnit.SECONDS));

        Thread watchdog = new Thread(() -> scheduler.advance(BATCH_TIMEOUT + 1), "watchdog-under-test");
        watchdog.start();
        assertTrue(blockingFallback.entered.await(5, TimeUnit.SECONDS), "看门狗应进入本地兜底重算");

        // 接管登记保持占用：同 ID 仍 Pending，异 ID 仍 GAME_BUSY（不产生空闲窗口）
        assertInstanceOf(CommandOutcome.Pending.class,
                svc.commandStatus(g.gameId(), g.sessionToken(), cmd.requestId()));
        CommandRequest other = playCommand(g.state().version(), single);
        assertEquals("GAME_BUSY", assertThrows(GameRuleException.class,
                () -> svc.submitCommand(g.gameId(), g.sessionToken(), other)).code());

        blockingFallback.release.countDown();
        watchdog.join(10_000);
        CommandOutcome.Completed completed = assertInstanceOf(CommandOutcome.Completed.class,
                svc.commandStatus(g.gameId(), g.sessionToken(), cmd.requestId()));
        assertTrue(completed.response().state().version() > 0L);

        blockingPrimary.release.countDown();
        worker.join(10_000);
        assertEquals(completed.response().state().version(), store.get(g.gameId()).state.version(),
                "迟到旧代次不得覆盖看门狗结果");
    }
}
