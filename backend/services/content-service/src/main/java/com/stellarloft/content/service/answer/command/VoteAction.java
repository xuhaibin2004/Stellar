package com.stellarloft.content.service.answer.command;

import com.stellarloft.content.domain.vo.VoteDirection;

/**
 * 投票动作。
 *
 * <p>回答投票与回答评论投票的四个动作<b>逐条相同</b>（赞同 / 取消赞同 / 反对 / 取消反对），
 * 差异只在「要不要记声望」与「事件载荷长什么样」，那两件事属于各自的 Exe。
 * 动作集合本身共用一份定义，避免两个 Cmd 各写一遍 {@code resultingDirection()}——
 * 一旦有人只改一边，两条投票链就会在「撤票后返回 NONE 还是 DOWN」上分叉。
 *
 * <p>四个 HTTP 端点共用一个执行入口，动作差异全部压进这个枚举，
 * 而不是拆成四个 Exe 各写一遍相同的校验链。
 */
public enum VoteAction {

    UPVOTE(VoteDirection.UP, false),
    CANCEL_UPVOTE(VoteDirection.UP, true),
    DOWNVOTE(VoteDirection.DOWN, false),
    CANCEL_DOWNVOTE(VoteDirection.DOWN, true);

    private final VoteDirection direction;
    private final boolean retract;

    VoteAction(VoteDirection direction, boolean retract) {
        this.direction = direction;
        this.retract = retract;
    }

    /** 作用在哪个方向的票上（撤票时是被撤销的方向） */
    public VoteDirection direction() {
        return direction;
    }

    /** true = 撤票（走 Gateway.retract）；false = 投票（走 Gateway.cast） */
    public boolean retract() {
        return retract;
    }

    /** 动作完成后的票向：撤票落到 NONE，投票落到目标方向 */
    public VoteDirection resultingDirection() {
        return retract ? VoteDirection.NONE : direction;
    }
}
