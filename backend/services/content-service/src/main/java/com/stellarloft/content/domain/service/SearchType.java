package com.stellarloft.content.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;

/**
 * 搜索类型；wire 值与 URL / JSON 一致，全部小写。
 */
public enum SearchType {
    POST("post"),
    QUESTION("question"),
    ANSWER("answer"),
    USER("user"),
    TAG("tag");

    private final String wire;

    SearchType(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    /** 内容类型（post / question / answer）：搜索过滤条件与回退计数的适用范围 */
    public boolean isContent() {
        return this != USER && this != TAG;
    }

    /**
     * 是否参与「搜索按标签匹配内容」（设计文档 6.1）：只有帖子与问题有自己的标签；
     * 回答的标签属于所属问题，若也按标签命中会出现「问题命中一次、回答再命中一次」的重复语义。
     */
    public boolean supportsTagMatch() {
        return this == POST || this == QUESTION;
    }

    public static SearchType fromWire(String value) {
        for (SearchType type : values()) {
            if (type.wire.equals(value)) {
                return type;
            }
        }
        throw new BizException(ErrorCode.VALIDATION_FAILED,
                "type 仅支持 post / question / answer / user / tag");
    }
}