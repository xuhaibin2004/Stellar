package com.stellarloft.mail.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.mail.entity.EmailPreference;
import com.stellarloft.mail.entity.EmailSuppression;
import com.stellarloft.mail.entity.EmailUnsubscribeToken;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.EmailPreferenceMapper;
import com.stellarloft.mail.map.EmailSuppressionMapper;
import com.stellarloft.mail.map.EmailUnsubscribeTokenMapper;
import com.stellarloft.mail.map.MailUserDirectoryMapper;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.MailAccountCleanupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 账号注销时邮件域清理实现：清理偏好 / 退订令牌 / 抑制记录三类用户数据，
 * 与原 {@code AccountDeletionServiceImpl.deleteMailData} 同口径，
 * 额外兜底按 {@code user_id} 删除关联抑制记录以保证跨库调用顺序下幂等。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailAccountCleanupServiceImpl implements MailAccountCleanupService {

    private final EmailPreferenceMapper emailPreferenceMapper;
    private final EmailOutboxMapper emailOutboxMapper;
    private final EmailUnsubscribeTokenMapper emailUnsubscribeTokenMapper;
    private final EmailSuppressionMapper emailSuppressionMapper;
    private final MailUserDirectoryMapper userDirectoryMapper;

    @Override
    @Transactional
    public void deleteUserMailData(Long userId) {
        if (userId == null) {
            return;
        }
        String email = userDirectoryMapper.findById(userId)
                .map(MailUserView::getEmail)
                .filter(StringUtils::hasText)
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .orElse(null);

        emailPreferenceMapper.delete(new LambdaQueryWrapper<EmailPreference>()
                .eq(EmailPreference::getUserId, userId));
        int outboxDeleted = emailOutboxMapper.deleteByUserId(userId);
        emailUnsubscribeTokenMapper.delete(new LambdaQueryWrapper<EmailUnsubscribeToken>()
                .eq(EmailUnsubscribeToken::getUserId, userId));
        emailSuppressionMapper.delete(new LambdaQueryWrapper<EmailSuppression>()
                .eq(EmailSuppression::getUserId, userId)
                .or(email != null, w -> w.eq(EmailSuppression::getEmail, email)));
        log.info("清理注销用户邮件数据完成: userId={}, outboxDeleted={}", userId, outboxDeleted);
    }
}
