package com.stellarloft.identity.api;

import com.stellarloft.identity.vo.RecoveryCodesResponse;
import com.stellarloft.identity.vo.TwoFactorDisableResponse;
import com.stellarloft.identity.vo.TwoFactorEnableResponse;
import com.stellarloft.identity.vo.TwoFactorSetupResponse;
import com.stellarloft.identity.api.TwoFactorStatus;
import com.stellarloft.identity.api.TwoFactorVerification;
import com.stellarloft.identity.service.AuthService;
import com.stellarloft.identity.domain.service.Base32;

/**
 * TOTP 两步验证（含恢复码）：设置 / 启用 / 关闭 / 重生成 + 登录编排。
 * 150–153 只认当前登录用户；149 由 AuthService 调 verifyLogin 编排。
 */
public interface TwoFactorService {

    /** 账号安全页展示：是否启用 / 是否有待启用种子 / 启用时间 / 剩余恢复码 */
    TwoFactorStatus status(Long userId);

    /** 生成待启用种子（覆盖旧种子），返回一次性 Base32 与 otpauth URI */
    TwoFactorSetupResponse setup(Long userId);

    /** 用当前待启用种子的 6 位码确认启用；成功后生成 10 个恢复码并返回明文 */
    TwoFactorEnableResponse enable(Long userId, String code);

    /** 当前密码 + TOTP / 恢复码，关闭 2FA 并清空恢复码 */
    TwoFactorDisableResponse disable(Long userId, String password, String code);

    /** 当前密码 + TOTP / 恢复码，重生成 10 个恢复码；旧未使用码全部失效 */
    RecoveryCodesResponse regenerateRecoveryCodes(Long userId, String password, String code);

    /** 登录编排用：是否已启用 */
    boolean isEnabled(Long userId);

    /** 登录编排用：校验 TOTP / 恢复码；不抛异常，由调用方翻译成 10007 */
    TwoFactorVerification verifyLogin(Long userId, String code);

    /** 剩余未使用恢复码数量（未启用返回 0） */
    int countUnusedRecoveryCodes(Long userId);
}
