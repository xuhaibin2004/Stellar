package com.stellarloft.notification.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;

/**
 * 会话参与者对（纯函数，无状态）。
 *
 * <p>两人之间只有一个会话：落库与查询都按用户 ID 升序归一化（userA &lt; userB），
 * 不用「谁先发起」区分 A/B；未读数归属由 user_a_id / user_b_id 决定。
 */
public record ConversationPair(long userAId, long userBId) {

    /**
     * 归一化构造：自己给自己 → 400/10001「不能给自己发私信」。
     */
    public static ConversationPair of(Long first, Long second) {
        if (first == null || second == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "接收者不能为空");
        }
        if (first.equals(second)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能给自己发私信");
        }
        return first < second ? new ConversationPair(first, second) : new ConversationPair(second, first);
    }
}