package com.guandan.service;

import com.guandan.domain.model.Action;
import com.guandan.domain.model.GameState;

import java.util.List;

/**
 * 处理中命令的不可变登记信息；可变状态只存在于受锁保护的 GameRecord。
 * originState/humanAction/startSeq 为看门狗重算的起点快照（均为不可变对象）。
 */
record CommandJob(String requestId, List<Object> fingerprint, long startVersion,
                  long generation, long deadlineMillis,
                  GameState originState, Action humanAction, long startSeq) {
    CommandJob {
        fingerprint = List.copyOf(fingerprint);
    }
}
