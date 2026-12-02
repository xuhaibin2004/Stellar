package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.LoginHistoryResponse;

/**
 * 登录历史自主查询：用户只读自己的 {@code t_login_audit} 行（含 SUCCESS / FAILED /
 * BLOCKED / CHALLENGE / RATE_LIMITED 全部已落地类型）。
 */
public interface AccountLoginHistoryService {

    /**
     * 分页查询当前用户的登录历史。
     *
     * @param userId 当前登录用户 ID（强制隔离键，绝不出现在请求参数里）
     * @param result 可选筛选（SUCCESS/FAILED/BLOCKED/CHALLENGE/RATE_LIMITED），非白名单值抛 10001
     * @param days   可选回溯天数，实际按 {@code min(days, retentionDays)} 截断
     */
    LoginHistoryResponse list(Long userId, int page, int pageSize, String result, Integer days);
}
