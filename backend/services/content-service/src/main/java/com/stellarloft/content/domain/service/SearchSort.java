package com.stellarloft.content.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;

/**
 * 搜索排序；wire 值与 URL / JSON 一致，全部小写。
 *
 * <p>适用范围见设计文档 4.3 排序矩阵：{@link #LIKES} 仅 post（{@code like_count}）与
 * answer（{@code upvote_count}）；问题表没有点赞 / 投票列，user / tag 无点赞语义，
 * 传 {@code likes} 由服务层按类型拒绝（10001），Mapper 不提供对应分支。
 * 搜索排序不携带板块列表的 {@code is_pinned} 运营语义。
 */
public enum SearchSort {
    RELEVANCE("relevance"),
    LATEST("latest"),
    HOT("hot"),
    LIKES("likes");

    private final String wire;

    SearchSort(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    public static SearchSort fromWire(String value) {
        for (SearchSort sort : values()) {
            if (sort.wire.equals(value)) {
                return sort;
            }
        }
        throw new BizException(ErrorCode.VALIDATION_FAILED,
                "sort 仅支持 relevance / latest / hot / likes");
    }
}
