package com.stellarloft.identity.vo;

/** 接口 189：失败不抛 404，返回 deleted=false + reason。 */
public record AccountDeletionConfirmResponse(
        boolean deleted,
        String reason,
        String emailMasked) {
}