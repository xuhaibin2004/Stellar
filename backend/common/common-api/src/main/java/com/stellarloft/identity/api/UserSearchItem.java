package com.stellarloft.identity.api;

import java.time.LocalDateTime;

/**
 * 用户搜索结果项（identity → content 内部接口）。
 *
 * <p>字段与内容域历史 {@code UserSearchRow} 完全一致，保证搜索响应契约不变。
 */
public record UserSearchItem(
        Long id,
        String username,
        String nickname,
        String avatarUrl,
        String role,
        String bio,
        LocalDateTime createdAt
) {
}
