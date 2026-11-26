package com.stellarloft.mail.service;

/**
 * 账号注销时的邮件域数据清理服务（I5）。
 */
public interface MailAccountCleanupService {

    /** 清理指定用户的偏好、退订令牌以及抑制记录（幂等）。 */
    void deleteUserMailData(Long userId);
}