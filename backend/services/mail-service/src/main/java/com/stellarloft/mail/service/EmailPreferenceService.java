package com.stellarloft.mail.service;

import com.stellarloft.mail.vo.EmailPreferenceResponse;
import com.stellarloft.mail.dto.UpdateEmailPreferenceRequest;
import com.stellarloft.mail.domain.service.MailCategory;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 邮件偏好：读取（不建行）/ 全量覆盖 upsert / 投递前判定。
 *
 * <p>三层过滤的第一层在这里：站内通知偏好决定「有没有通知」，本服务决定「要不要发邮件」，
 * 调度器投递前还会再查一次（退订 / 关总开关要立即生效）。
 */
public interface EmailPreferenceService {

    /** 无行时返回 enabled=false / 五类 true / 免打扰关闭；email 为注册邮箱（可能 null） */
    EmailPreferenceResponse get(Long userId);

    /** 全量覆盖 upsert；enabled=true 但没有邮箱 → 400/10001；免打扰开始与结束相同 → 400/10001 */
    EmailPreferenceResponse update(Long userId, UpdateEmailPreferenceRequest request);

    /**
     * 该类邮件是否允许发送：
     * TEST 恒 true；SECURITY 只看总开关；其余类别 = 总开关 && 对应开关。
     */
    boolean isEnabled(Long userId, MailCategory category);

    /**
     * 当前是否处于免打扰窗口；是则返回窗口结束时间（用于把邮件延迟到窗口结束）。
     * 无偏好行 / 免打扰关闭 / 窗口无效 / 当前不在窗口内 → Optional.empty()。
     */
    Optional<LocalDateTime> quietEndFor(Long userId, LocalDateTime now);
}