package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "登录设备列表")
public record AccountSessionListResponse(
        List<AccountSessionItem> items,
        int total) {
}