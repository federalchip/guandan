package com.guandan.service;

import com.guandan.domain.model.Action;
import com.guandan.domain.model.GameState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 处理中命令的不可变登记信息；可变状态只存在于受锁保护的 GameRecord。
 * originState/humanAction/startSeq 为看门狗重算的起点快照（均为不可变对象）。
 * 指纹允许含 null 元素（PASS 的 card_ids/interpretation_key 有意为 null，
 * 区别于字符串 "null"），故用 null 容忍的防御性拷贝而非 List.copyOf。
 */
record CommandJob(String requestId, List<Object> fingerprint, long startVersion,
                  long generation, long deadlineMillis,
                  GameState originState, Action humanAction, long startSeq) {
    CommandJob {
        fingerprint = Collections.unmodifiableList(new ArrayList<>(fingerprint));
    }
}
