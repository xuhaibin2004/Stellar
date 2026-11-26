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