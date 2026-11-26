package com.stellarloft.mail.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.web.PageResults;
import com.stellarloft.mail.converter.EmailSuppressionConverter;
import com.stellarloft.mail.vo.EmailSuppressionAdminItem;
import com.stellarloft.mail.vo.EmailSuppressionResponse;
import com.stellarloft.mail.entity.EmailSuppression;
import com.stellarloft.mail.map.EmailSuppressionMapper;
import com.stellarloft.mail.map.MailUserDirectoryMapper;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.support.MailMetrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Optional;

/**
 * 抑制列表实现。
 *
 * <p>归一化在 Java 层做（trim + Locale.ROOT 小写），列不设 collation 依赖。
 * 写入走 uk_email 幂等：同一地址重复硬退信只保留一行，DuplicateKeyException 静默吞掉
 * （镜像 {@code EmailUnsubscribeServiceImpl.issue} 的先例）。
 *
 * <p>日志只记 outboxId / userId —— 邮箱是 PII，全模块一致不打印。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailSuppressionServiceImpl implements EmailSuppressionService {

    /** 抑制原因常量：与 V23 列注释逐字一致 */
    public static final String REASON_BOUNCE_PERMANENT = "BOUNCE_PERMANENT";

    private final EmailSuppressionMapper suppressionMapper;
    private final MailUserDirectoryMapper userDirectoryMapper;

    private static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public boolean isSuppressed(String email) {
        String normalized = normalize(email);
        if (normalized == null || normalized.isBlank()) {
            return false;
        }
        Long count = suppressionMapper.selectCount(Wrappers.<EmailSuppression>lambdaQuery()
                .eq(EmailSuppression::getEmail, normalized));
        return count != null && count > 0;
    }

    @Override
    @Transactional
    public void recordBounce(String email, Long userId, Long outboxId) {
        String normalized = normalize(email);
        if (normalized == null || normalized.isBlank()) {
            return;
        }
        EmailSuppression row = new EmailSuppression();
        row.setEmail(normalized);
        row.setUserId(userId);
        row.setReason(REASON_BOUNCE_PERMANENT);
        row.setOutboxId(outboxId);
        try {
            suppressionMapper.insert(row);
            MailMetrics.suppressionRecorded();
            log.info("邮件抑制: outboxId={}, userId={}", outboxId, userId);
        } catch (DuplicateKeyException e) {
            // 同地址重复硬退信：uk_email 幂等，保留首行即可
        }
    }

    private Optional<EmailSuppression> findByEmail(String email) {
        String normalized = normalize(email);
        if (normalized == null || normalized.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(suppressionMapper.selectOne(Wrappers.<EmailSuppression>lambdaQuery()
                .eq(EmailSuppression::getEmail, normalized)));
    }

    @Override
    @Transactional
    public void deleteByEmail(String email) {
        String normalized = normalize(email);
        if (normalized == null || normalized.isBlank()) {
            return;
        }
        suppressionMapper.delete(Wrappers.<EmailSuppression>lambdaQuery()
                .eq(EmailSuppression::getEmail, normalized));
    }

    @Override
    public EmailSuppressionResponse statusOf(Long userId) {
        if (userId == null) {
            return EmailSuppressionConverter.toVo(null);
        }
        String email = userDirectoryMapper.findById(userId).map(MailUserView::getEmail).orElse(null);
        return EmailSuppressionConverter.toVo(findByEmail(email).orElse(null));
    }

    @Override
    public PageResult<EmailSuppressionAdminItem> adminPage(int page, int pageSize) {
        Page<EmailSuppression> result = suppressionMapper.selectPage(
                new Page<>(page, pageSize),
                Wrappers.<EmailSuppression>lambdaQuery()
                        .orderByDesc(EmailSuppression::getCreatedAt));
        // 脱敏在 Service 内完成：明文地址不出本类（Controller 只见 maskedEmail）
        return PageResults.from(result.convert(EmailSuppressionConverter::toAdminItem));
    }

    @Override
    public boolean releaseById(long id) {
        // 镜像换绑确认 deleteByEmail 的物理删行语义；行不存在返回 false，Controller 转 404
        return suppressionMapper.deleteById(id) > 0;
    }
}