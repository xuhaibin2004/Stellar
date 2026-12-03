package com.stellarloft.identity.api;

import java.time.LocalDateTime;

/**
 * 封禁账号核验通过后的只读快照：{@code verify-banned-credentials} 的成功响应体。
 *
 * <p>仅在凭证正确且当前确为 {@code BANNED}（未到期）时返回；不含 token，不走登录流程。
 */
public record BannedAccountSnapshot(
        Long userId,
        LocalDateTime bannedUntil,
        String punishReason
) {
}
