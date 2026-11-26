package com.stellarloft.mail.service;

import com.stellarloft.mail.vo.EmailUnsubscribeInfoResponse;
import com.stellarloft.mail.vo.EmailUnsubscribeResponse;
import com.stellarloft.mail.entity.EmailUnsubscribeToken;
import com.stellarloft.mail.domain.service.MailCategory;

/**
 * 邮件退订：发 token / 只读展示 / 确认退订。
 *
 * <p>GET 与 POST 严格分离：GET 只展示（邮件客户端 / 安全网关会预取链接，绝不能有副作用），
 * POST 才 markUsed + 改偏好。
 */
public interface EmailUnsubscribeService {

    /** 复用未使用、未过期的同用户同类别 token；没有则新建（默认 90 天） */
    EmailUnsubscribeToken issue(Long userId, MailCategory category);

    /** 公开：token 信息（邮箱脱敏）；无效 / 过期 / 已用都返回 valid=false，不抛 404 */
    EmailUnsubscribeInfoResponse info(String token);

    /** 公开：确认退订；scope=CATEGORY（默认）或 ALL；无效 token 返回 unsubscribed=false + reason */
    EmailUnsubscribeResponse unsubscribe(String token, String scope);
}