package com.stellarloft.mail.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.converter.EmailUnsubscribeConverter;
import com.stellarloft.mail.vo.EmailUnsubscribeInfoResponse;
import com.stellarloft.mail.vo.EmailUnsubscribeResponse;
import com.stellarloft.mail.entity.EmailPreference;
import com.stellarloft.mail.entity.EmailUnsubscribeToken;
import com.stellarloft.mail.map.EmailPreferenceMapper;
import com.stellarloft.mail.map.EmailUnsubscribeTokenMapper;
import com.stellarloft.mail.map.MailUserDirectoryMapper;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.EmailUnsubscribeService;
import com.stellarloft.mail.domain.service.MailCategory;
import com.stellarloft.common.util.MailMask;
import com.stellarloft.mail.domain.service.MailTokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 退订实现。
 *
 * <p>三个不可动摇的语义：
 * <ol>
 *   <li>{@code info()} 零写操作 —— 邮件客户端预取链接不能造成退订；</li>
 *   <li>{@code markUsed} 是 {@code WHERE used_at IS NULL} 的条件 UPDATE —— 双击 / 并发只有一个成功；</li>
 *   <li>ALL 只关总开关，五类开关原样保留 —— 用户重新开启时恢复原偏好。</li>
 * </ol>
 *
 * <p>日志只记 tokenId / userId / category / scope，不打印 token 明文与邮箱。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailUnsubscribeServiceImpl implements EmailUnsubscribeService {

    private static final String SCOPE_ALL = "ALL";
    private static final String SCOPE_CATEGORY = "CATEGORY";

    private final EmailUnsubscribeTokenMapper tokenMapper;
    private final EmailPreferenceMapper preferenceMapper;
    private final MailUserDirectoryMapper userDirectoryMapper;
    private final MailProperties properties;
    private final Clock clock;

    @Override
    @Transactional
    public EmailUnsubscribeToken issue(Long userId, MailCategory category) {
        if (category == null || !category.isUnsubscribable()) {
            throw new IllegalArgumentException("该类别不支持退订链接: " + category);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        EmailUnsubscribeToken reusable = tokenMapper.findReusable(userId, category.name(), now);
        if (reusable != null) {
            return reusable;
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            EmailUnsubscribeToken token = new EmailUnsubscribeToken();
            token.setToken(MailTokens.newToken());
            token.setUserId(userId);
            token.setCategory(category.name());
            token.setExpiresAt(now.plusDays(properties.getUnsubscribeTokenDays()));
            try {
                tokenMapper.insert(token);
                return token;
            } catch (DuplicateKeyException e) {
                // 32 字节随机 token 撞 uk_token 概率可忽略；真撞了重生成一次
                log.warn("退订 token 撞唯一键，重试: userId={}, category={}", userId, category);
            }
        }
        throw new IllegalStateException("退订 token 生成失败");
    }

    @Override
    public EmailUnsubscribeInfoResponse info(String token) {
        if (token == null || token.isBlank()) {
            return EmailUnsubscribeConverter.invalidInfo();
        }
        EmailUnsubscribeToken row = tokenMapper.findByToken(token);
        if (row == null) {
            return EmailUnsubscribeConverter.invalidInfo();
        }
        MailCategory category = MailCategory.parse(row.getCategory());
        boolean used = row.getUsedAt() != null;
        boolean expired = row.getExpiresAt() == null || !row.getExpiresAt().isAfter(LocalDateTime.now(clock));
        String emailMasked = userDirectoryMapper.findById(row.getUserId())
                .map(MailUserView::getEmail)
                .map(MailMask::maskEmail)
                .orElse("");
        return EmailUnsubscribeConverter.toInfo(row.getCategory(), category, emailMasked, used, expired);
    }

    @Override
    @Transactional
    public EmailUnsubscribeResponse unsubscribe(String token, String scope) {
        if (token == null || token.isBlank()) {
            return EmailUnsubscribeConverter.invalid();
        }
        EmailUnsubscribeToken row = tokenMapper.findByToken(token);
        if (row == null) {
            return EmailUnsubscribeConverter.invalid();
        }
        if (row.getUsedAt() != null) {
            return EmailUnsubscribeConverter.used(row.getCategory());
        }
        if (row.getExpiresAt() == null || !row.getExpiresAt().isAfter(LocalDateTime.now(clock))) {
            return EmailUnsubscribeConverter.expired(row.getCategory());
        }
        String normalizedScope = SCOPE_ALL.equalsIgnoreCase(scope) ? SCOPE_ALL : SCOPE_CATEGORY;
        // 条件 UPDATE：并发双击只有一个能拿到 1 行
        if (tokenMapper.markUsed(row.getId(), LocalDateTime.now(clock)) == 0) {
            return EmailUnsubscribeConverter.usedWithScope(row.getCategory(), normalizedScope);
        }
        applyPreference(row.getUserId(), MailCategory.parse(row.getCategory()), normalizedScope);
        log.info("邮件退订: tokenId={}, userId={}, category={}, scope={}",
                row.getId(), row.getUserId(), row.getCategory(), normalizedScope);
        return EmailUnsubscribeConverter.success(row.getCategory(), normalizedScope);
    }

    // ===== 内部 =====

    /**
     * 无偏好行时：
     * ALL → 建 enabled=0（用户明确不想收全部邮件）；
     * CATEGORY → 建 enabled=1 + 目标类别 0 —— token 证明他曾经收到过邮件，
     * 说明总开关是开的，只是不想要这一类。
     */
    private void applyPreference(Long userId, MailCategory category, String scope) {
        EmailPreference row = preferenceMapper.selectOne(Wrappers.<EmailPreference>lambdaQuery()
                .eq(EmailPreference::getUserId, userId));
        if (row == null) {
            EmailPreference fresh = new EmailPreference();
            fresh.setUserId(userId);
            fresh.setEnabled(SCOPE_ALL.equals(scope) ? 0 : 1);
            fresh.setCommentEnabled(1);
            fresh.setMentionEnabled(1);
            fresh.setQaEnabled(1);
            fresh.setFollowEnabled(1);
            fresh.setDigestEnabled(1);
            if (!SCOPE_ALL.equals(scope)) {
                setCategory(fresh, category, 0);
            }
            try {
                preferenceMapper.insert(fresh);
            } catch (DuplicateKeyException e) {
                applyPreferenceUpdate(userId, category, scope);
            }
            return;
        }
        applyPreferenceUpdate(userId, category, scope);
    }

    private void applyPreferenceUpdate(Long userId, MailCategory category, String scope) {
        if (SCOPE_ALL.equals(scope)) {
            preferenceMapper.update(null, Wrappers.<EmailPreference>lambdaUpdate()
                    .eq(EmailPreference::getUserId, userId)
                    .set(EmailPreference::getEnabled, 0));
            return;
        }
        if (category == null) {
            return;
        }
        switch (category) {
            case COMMENT -> preferenceMapper.update(null, Wrappers.<EmailPreference>lambdaUpdate()
                    .eq(EmailPreference::getUserId, userId)
                    .set(EmailPreference::getCommentEnabled, 0));
            case MENTION -> preferenceMapper.update(null, Wrappers.<EmailPreference>lambdaUpdate()
                    .eq(EmailPreference::getUserId, userId)
                    .set(EmailPreference::getMentionEnabled, 0));
            case QA -> preferenceMapper.update(null, Wrappers.<EmailPreference>lambdaUpdate()
                    .eq(EmailPreference::getUserId, userId)
                    .set(EmailPreference::getQaEnabled, 0));
            case FOLLOW -> preferenceMapper.update(null, Wrappers.<EmailPreference>lambdaUpdate()
                    .eq(EmailPreference::getUserId, userId)
                    .set(EmailPreference::getFollowEnabled, 0));
            case DIGEST -> preferenceMapper.update(null, Wrappers.<EmailPreference>lambdaUpdate()
                    .eq(EmailPreference::getUserId, userId)
                    .set(EmailPreference::getDigestEnabled, 0));
            case SECURITY, TEST -> {
                // 这两种类别没有退订链接，防御式忽略（正常流程不会走到这里）
            }
        }
    }

    private static void setCategory(EmailPreference row, MailCategory category, int value) {
        if (category == null) {
            return;
        }
        switch (category) {
            case COMMENT -> row.setCommentEnabled(value);
            case MENTION -> row.setMentionEnabled(value);
            case QA -> row.setQaEnabled(value);
            case FOLLOW -> row.setFollowEnabled(value);
            case DIGEST -> row.setDigestEnabled(value);
            case SECURITY, TEST -> {
                // 无退订链接的类别不写开关
            }
        }
    }
}