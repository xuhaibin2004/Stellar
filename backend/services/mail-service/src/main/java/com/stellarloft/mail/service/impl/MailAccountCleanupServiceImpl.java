package com.stellarloft.mail.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.mail.entity.EmailPreference;
import com.stellarloft.mail.entity.EmailSuppression;
import com.stellarloft.mail.entity.EmailUnsubscribeToken;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.EmailPreferenceMapper;
import com.stellarloft.mail.map.EmailSuppressionMapper;
import com.stellarloft.mail.map.EmailUnsubscribeTokenMapper;
import com.stellarloft.mail.client.IdentityMailUserClient;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.MailAccountCleanupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 账号注销时邮件域清理实现：清理 outbox / 偏好 / 退订令牌 / 抑制记录四类用户数据，
 * 与原 {@code AccountDeletionServiceImpl.deleteMailData} 同口径，
 * 额外兜底按 {@code user_id} 删除关联抑制记录以保证跨库调用顺序下幂等。
 *
 * <p>outbox 需要两刀：按 {@code user_id} 删账号邮件，再按邮箱删 {@code user_id IS NULL} 的
 * 注册验证码行（V40），否则明文收件邮箱与验证码会滞留到保留期结束。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailAccountCleanupServiceImpl implements MailAccountCleanupService {

    private final EmailPreferenceMapper emailPreferenceMapper;
    private final EmailOutboxMapper emailOutboxMapper;
    private final EmailUnsubscribeTokenMapper emailUnsubscribeTokenMapper;
    private final EmailSuppressionMapper emailSuppressionMapper;
    private final IdentityMailUserClient userDirectory;
    private final TransactionTemplate transactionTemplate;

    @Override
    public void deleteUserMailData(Long userId) {
        if (userId == null) {
            return;
        }
        // 目录查询是跨服务 Feign：必须在事务外，事务只覆盖四张表的删除
        String email = userDirectory.findById(userId)
                .map(MailUserView::getEmail)
                .filter(StringUtils::hasText)
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .orElse(null);

        int[] counts = transactionTemplate.execute(status -> {
            emailPreferenceMapper.delete(new LambdaQueryWrapper<EmailPreference>()
                    .eq(EmailPreference::getUserId, userId));
            int outboxDeleted = emailOutboxMapper.deleteByUserId(userId);
            // V40：注册验证码在建号前发出，user_id 为 NULL，按 user_id 删不到，必须按邮箱再收口一次，
            // 否则明文 to_email + 6 位验证码会一直留到 30 天保留期结束。
            int anonymousOutboxDeleted = email == null ? 0 : emailOutboxMapper.deleteAnonymousByEmail(email);
            emailUnsubscribeTokenMapper.delete(new LambdaQueryWrapper<EmailUnsubscribeToken>()
                    .eq(EmailUnsubscribeToken::getUserId, userId));
            emailSuppressionMapper.delete(new LambdaQueryWrapper<EmailSuppression>()
                    .eq(EmailSuppression::getUserId, userId)
                    .or(email != null, w -> w.eq(EmailSuppression::getEmail, email)));
            return new int[]{outboxDeleted, anonymousOutboxDeleted};
        });
        log.info("清理注销用户邮件数据完成: userId={}, outboxDeleted={}, anonymousOutboxDeleted={}",
                userId, counts == null ? 0 : counts[0], counts == null ? 0 : counts[1]);
    }
}
