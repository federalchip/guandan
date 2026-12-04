package com.guandan.service;

import com.guandan.api.dto.ActionRequest;
import com.guandan.api.dto.CommandRequest;
import com.guandan.api.dto.CreatedGame;
import com.guandan.api.dto.LegalActionsResponse;
import com.guandan.api.dto.MoveView;
import com.guandan.bots.RandomLegalPolicy;
import com.guandan.domain.model.GameRuleException;
import com.guandan.domain.model.Phase;
import com.guandan.engine.GameEngine;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 牌局回收确定性测试：假时钟控制闲置时长，手动触发扫描，不依赖真实等待。 */
class GameEvictionTest {

    private static final long SEED = 42L;
    private static final long TTL = 600_000L;

    private final MutableClock clock = new MutableClock();
    private final ManualWatchdogScheduler scheduler = new ManualWatchdogScheduler(clock);
    private final ManualExecutor executor = new ManualExecutor();

    static final class ManualExecutor implements Executor {
        final Deque<Runnable> queue = new ArrayDeque<>();
        @Override public void execute(Runnable command) { queue.add(command); }
        void drain() { Runnable r; while ((r = queue.poll()) != null) r.run(); }
    }

    private GameService service(InMemoryGameStore store) {
        return new GameService(store, () -> SEED, RandomLegalPolicy::chooseAction, GameEngine::applyAction,
                executor, new AsyncCommandConfig(false, 12_000L, 500L), RandomLegalPolicy::chooseAction,
                clock, scheduler, new EvictionConfig(true, TTL, 300_000L));
    }

    private static MoveView firstSingle(LegalActionsResponse la) {
        return la.moves().stream().filter(m -> "SINGLE".equals(m.kind())).findFirst().orElseThrow();
    }

    private static CommandRequest commandFor(long version, MoveView mv) {
        return new CommandRequest(UUID.randomUUID().toString(), version,
                new ActionRequest("PLAY", mv.cardIds(), mv.interpretationKey()));
    }

    private static CommandRequest passCommand(long version) {
        return new CommandRequest(UUID.randomUUID().toString(), version,
                new ActionRequest("PASS", null, null));
    }

    /** 以首个合法动作反复推进直到终局；压不住时过牌；单命令整批推进，同种子下确定性收敛。 */
    private void playUntilFinished(GameService svc, InMemoryGameStore store, CreatedGame g) {
        for (int i = 0; i < 200; i++) {
            if (store.get(g.gameId()).state.phase() == Phase.FINISHED) {
                return;
            }
            LegalActionsResponse la = svc.legalActions(g.gameId(), g.sessionToken());
            CommandRequest cmd = la.moves().isEmpty()
                    ? passCommand(la.version())
                    : commandFor(la.version(), la.moves().get(0));
            svc.submitCommand(g.gameId(), g.sessionToken(), cmd);
            executor.drain();
        }
        throw new IllegalStateException("200 轮内未终局");
    }

    @Test
    void test_finished_game_evicted_after_ttl_and_token_invalidated() {
        InMemoryGameStore store = new InMemoryGameStore();
        GameService svc = service(store);
        CreatedGame g = svc.createGame();
        playUntilFinished(svc, store, g);
        assertEquals(Phase.FINISHED, store.get(g.gameId()).state.phase());
        assertEquals(1, store.size());

        clock.advance(TTL + 1);   // 闲置超过 TTL，期间无任何访问
        svc.sweepExpiredGames();

        assertEquals(0, store.size(), "已结算且闲置超时的局被回收");
        assertNull(store.get(g.gameId()));
        assertNull(store.gameIdForToken(g.sessionToken()), "令牌索引一并清理");
        assertEquals("GAME_NOT_FOUND", assertThrows(GameRuleException.class,
                () -> svc.getGame(g.gameId(), g.sessionToken())).code(), "回收后走既有旧局失效提示");
    }

    @Test
    void test_finished_game_recently_active_not_evicted() {
        InMemoryGameStore store = new InMemoryGameStore();
        GameService svc = service(store);
        CreatedGame g = svc.createGame();
        playUntilFinished(svc, store, g);

        clock.advance(TTL - 1_000);
        assertNotNull(svc.getGame(g.gameId(), g.sessionToken()), "访问刷新闲置计时");
        clock.advance(TTL - 1_000);   // 距上次访问仍不足 TTL
        svc.sweepExpiredGames();

        assertEquals(1, store.size(), "闲置未达 TTL 不回收");
        assertNotNull(store.get(g.gameId()));
    }

    @Test
    void test_playing_game_never_evicted() {
        InMemoryGameStore store = new InMemoryGameStore();
        GameService svc = service(store);
        CreatedGame g = svc.createGame();
        svc.submitCommand(g.gameId(), g.sessionToken(), commandFor(g.state().version(),
                firstSingle(svc.legalActions(g.gameId(), g.sessionToken()))));
        executor.drain();
        assertEquals(Phase.PLAYING, store.get(g.gameId()).state.phase(), "首个批次后仍轮到真人");

        clock.advance(TTL * 10);
        svc.sweepExpiredGames();

        assertEquals(1, store.size(), "进行中的局永不回收");
        assertNotNull(store.get(g.gameId()));
    }

    @Test
    void test_sweep_removes_only_expired_finished_games() {
        InMemoryGameStore store = new InMemoryGameStore();
        GameService svc = service(store);
        CreatedGame finished = svc.createGame();
        playUntilFinished(svc, store, finished);
        CreatedGame playing = svc.createGame();
        CreatedGame recent = svc.createGame();
        playUntilFinished(svc, store, recent);

        clock.advance(TTL + 1);   // finished 闲置超时；playing 进行中；recent 刚被访问
        svc.getGame(recent.gameId(), recent.sessionToken());   // recent 刚被访问：刷新闲置标记
        svc.sweepExpiredGames();

        assertEquals(2, store.size());
        assertNull(store.get(finished.gameId()));
        assertNotNull(store.get(playing.gameId()));
        assertNotNull(store.get(recent.gameId()));
        assertNull(store.gameIdForToken(finished.sessionToken()), "仅被回收局的令牌被清理");
    }
}
