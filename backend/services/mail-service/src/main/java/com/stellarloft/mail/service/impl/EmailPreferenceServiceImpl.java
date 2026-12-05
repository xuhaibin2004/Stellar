package com.stellarloft.mail.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.mail.converter.EmailPreferenceConverter;
import com.stellarloft.mail.vo.EmailPreferenceResponse;
import com.stellarloft.mail.dto.UpdateEmailPreferenceRequest;
import com.stellarloft.mail.entity.EmailPreference;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.EmailPreferenceMapper;
import com.stellarloft.mail.client.IdentityMailUserClient;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.EmailPreferenceService;
import com.stellarloft.mail.domain.service.MailCategory;
import com.stellarloft.mail.domain.service.MailQuietHours;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Objects;
import java.util.Optional;

/**
 * 邮件偏好实现。
 *
 * <p>「无行 = 总开关关闭、五类默认开启；免打扰默认关闭」贯穿三处：get、isEnabled、update 的首次写入。
 * 因此 update 永远不会写出一行「enabled=0 但五类全 0」的脏数据。
 *
 * <p>并发首次写入靠 uk_user + 撞键转条件 UPDATE：与既有
 * {@code NotificationPreferenceServiceImpl} 同口径（已通过真库并发验收）。
 *
 * <p>日志只记 userId，不打印邮箱。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailPreferenceServiceImpl implements EmailPreferenceService {

    private final EmailPreferenceMapper preferenceMapper;
    private final EmailOutboxMapper outboxMapper;
    private final IdentityMailUserClient userDirectory;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    @Override
    public EmailPreferenceResponse get(Long userId) {
        EmailPreference row = find(userId);
        MailUserView user = userDirectory.findById(userId).orElse(null);
        String email = user == null ? null : user.getEmail();
        boolean emailAvailable = email != null && !email.isBlank();
        if (row == null) {
            return EmailPreferenceConverter.toVo(null, email, emailAvailable,
                    outboxMapper.findLastSentAt(userId));
        }
        return EmailPreferenceConverter.toVo(row, email, emailAvailable,
                outboxMapper.findLastSentAt(userId));
    }

    @Override
    public EmailPreferenceResponse update(Long userId, UpdateEmailPreferenceRequest request) {
        if (request.quietStart() == null || request.quietEnd() == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "免打扰时间不能为空");
        }
        if (request.quietStart().equals(request.quietEnd())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "免打扰开始与结束时间不能相同");
        }
        // 目录查询是跨服务 Feign：事务外查一次即可（原实现事务内查了两次）
        String email = userDirectory.findById(userId).map(MailUserView::getEmail).orElse(null);
        boolean emailAvailable = email != null && !email.isBlank();
        if (Boolean.TRUE.equals(request.enabled()) && !emailAvailable) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请先填写邮箱后再开启邮件通知");
        }
        transactionTemplate.executeWithoutResult(status -> {
            EmailPreference existing = find(userId);
            // 只有免打扰设置变化才释放延迟行：关闭 / 改窗口要立即生效；只改类别开关不扰动
            boolean quietChanged = existing != null && (
                    !Objects.equals(existing.getQuietEnabled(), EmailPreferenceConverter.bit(request.quietEnabled()))
                    || !Objects.equals(existing.getQuietStart(), request.quietStart())
                    || !Objects.equals(existing.getQuietEnd(), request.quietEnd()));
            if (existing == null) {
                EmailPreference fresh = new EmailPreference();
                fresh.setUserId(userId);
                EmailPreferenceConverter.apply(fresh, request);
                try {
                    preferenceMapper.insert(fresh);
                } catch (DuplicateKeyException e) {
                    // 并发首次 PUT：另一个请求已插入，转为条件 UPDATE
                    applyUpdate(userId, request);
                }
            } else {
                applyUpdate(userId, request);
            }
            if (quietChanged) {
                outboxMapper.releaseDeferred(userId, LocalDateTime.now(clock));
            }
        });
        log.debug("邮件偏好已更新: userId={}", userId);
        return EmailPreferenceConverter.toVo(find(userId), email, emailAvailable,
                outboxMapper.findLastSentAt(userId));
    }

    @Override
    public boolean isEnabled(Long userId, MailCategory category) {
        // 测试邮件由用户显式点按钮触发，不受偏好约束（后端只检查邮箱与频率）
        if (category == MailCategory.TEST) {
            return true;
        }
        EmailPreference row = find(userId);
        if (row == null || !EmailPreferenceConverter.enabled(row)) {
            return false;
        }
        // 账号与安全类不受类别开关约束：处罚 / 审核结果不能被淹没
        if (category == MailCategory.SECURITY) {
            return true;
        }
        if (category == null) {
            return false;
        }
        return switch (category) {
            case COMMENT -> EmailPreferenceConverter.flag(row.getCommentEnabled());
            case MENTION -> EmailPreferenceConverter.flag(row.getMentionEnabled());
            case QA -> EmailPreferenceConverter.flag(row.getQaEnabled());
            case FOLLOW -> EmailPreferenceConverter.flag(row.getFollowEnabled());
            case DIGEST -> EmailPreferenceConverter.flag(row.getDigestEnabled());
            // 穷尽 switch：新增类别时编译器会强制在这里做出决定，不会被 default 吞掉
            case SECURITY -> true;
            case TEST -> true;
        };
    }

    @Override
    public Optional<LocalDateTime> quietEndFor(Long userId, LocalDateTime now) {
        if (userId == null || now == null) {
            return Optional.empty();
        }
        EmailPreference row = find(userId);
        if (row == null || !EmailPreferenceConverter.on(row.getQuietEnabled())) {
            return Optional.empty();
        }
        LocalTime start = EmailPreferenceConverter.quietStart(row.getQuietStart());
        LocalTime end = EmailPreferenceConverter.quietEnd(row.getQuietEnd());
        if (start.equals(end) || !MailQuietHours.isQuiet(now.toLocalTime(), start, end)) {
            return Optional.empty();
        }
        return Optional.of(MailQuietHours.nextEnd(now, start, end));
    }

    // ===== 内部 =====

    private EmailPreference find(Long userId) {
        if (userId == null) {
            return null;
        }
        return preferenceMapper.selectOne(Wrappers.<EmailPreference>lambdaQuery()
                .eq(EmailPreference::getUserId, userId));
    }

    private void applyUpdate(Long userId, UpdateEmailPreferenceRequest request) {
        // 显式 set 全部九个字段：不依赖 updateById 的 null 跳过语义
        preferenceMapper.update(null, Wrappers.<EmailPreference>lambdaUpdate()
                .eq(EmailPreference::getUserId, userId)
                .set(EmailPreference::getEnabled, EmailPreferenceConverter.bit(request.enabled()))
                .set(EmailPreference::getCommentEnabled, EmailPreferenceConverter.bit(request.commentEnabled()))
                .set(EmailPreference::getMentionEnabled, EmailPreferenceConverter.bit(request.mentionEnabled()))
                .set(EmailPreference::getQaEnabled, EmailPreferenceConverter.bit(request.qaEnabled()))
                .set(EmailPreference::getFollowEnabled, EmailPreferenceConverter.bit(request.followEnabled()))
                .set(EmailPreference::getDigestEnabled, EmailPreferenceConverter.bit(request.digestEnabled()))
                .set(EmailPreference::getQuietEnabled, EmailPreferenceConverter.bit(request.quietEnabled()))
                .set(EmailPreference::getQuietStart, request.quietStart())
                .set(EmailPreference::getQuietEnd, request.quietEnd()));
    }
}
