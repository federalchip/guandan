package com.guandan.service;

import com.guandan.domain.model.GameState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 一局的可变记录：状态、公开事件、幂等账本、事件序号与每局 {@link ReentrantLock}。
 * 所有可变字段仅在持有 {@link #lock} 时读写；lastActivityMillis 为 volatile 闲置标记，由鉴权路径无锁更新；
 * ConcurrentHashMap 只管理局记录，不代替整局锁。
 */
final class GameRecord {

    final String gameId;
    final String sessionToken;
    final long gameSeed;
    final ReentrantLock lock = new ReentrantLock();
    final List<SequencedEvent> events = new ArrayList<>();
    final Map<String, CachedCommand> idempotency = new HashMap<>();
    final boolean asyncMode;
    final Map<String, CachedFailure> failures = new HashMap<>();
    CommandJob currentJob;
    long jobGeneration;
    long nextSeq = 1;
    volatile GameState state;
    volatile long lastActivityMillis;

    GameRecord(String gameId, String sessionToken, long gameSeed, GameState state) {
        this(gameId, sessionToken, gameSeed, state, false);
    }

    GameRecord(String gameId, String sessionToken, long gameSeed, GameState state, boolean asyncMode) {
        this.gameId = gameId;
        this.sessionToken = sessionToken;
        this.gameSeed = gameSeed;
        this.state = state;
        this.asyncMode = asyncMode;
    }
}
