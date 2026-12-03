package com.stellarloft.mail.domain.service;

import com.stellarloft.common.util.MailMask;
import com.stellarloft.mail.dto.DigestMailGroup;
import org.springframework.web.util.HtmlUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 邮件模板：Java 字符串 + HtmlUtils 转义，不引入模板引擎。
 *
 * <p>正文直接使用站内通知的文案快照（content），保证邮件与站内看到的是同一句话；
 * 不重新拼标题 / 昵称，避免两套文案漂移。
 *
 * <p>两条硬约束：
 * <ol>
 *   <li>主题必须去掉 \r / \n 并截断到 80 code point —— 防邮件头注入；</li>
 *   <li>正文里的昵称与文案全部 HtmlUtils 转义 —— 内容是用户产物，不能直接拼进 HTML。</li>
 * </ol>
 */
public final class MailTemplates {

    /** 主题总长上限（含「[繁星阁] 」前缀，按 code point 计） */
    private static final int SUBJECT_MAX_CODE_POINTS = 80;

    private static final String SUBJECT_PREFIX = "[繁星阁] ";

    /** 正文文案上限：再长就截断，邮件不是阅读器 */
    private static final int CONTENT_MAX_CODE_POINTS = 500;

    private static final String FALLBACK_NICKNAME = "同学";

    /** 渲染结果：一段主题 + 纯文本 + HTML（三者内容必须一致） */
    public record RenderedMail(String subject, String text, String html) {
    }

    public static RenderedMail notification(MailCategory category, String nickname, String content,
                                            String link, String unsubscribeUrl, String settingsUrl) {
        String safeNickname = nickname == null || nickname.isBlank() ? FALLBACK_NICKNAME : nickname.trim();
        String safeContent = truncate(oneLine(content), CONTENT_MAX_CODE_POINTS);
        // 前缀固定保留，只截断正文部分，保证总长 ≤ 80 且不切碎前缀
        String subject = SUBJECT_PREFIX + truncate(safeContent, SUBJECT_MAX_CODE_POINTS - SUBJECT_PREFIX.length());
        String footerText = footerText(category, unsubscribeUrl, settingsUrl);
        String text = safeNickname + "，你好：\n\n"
                + safeContent + "\n\n"
                + "查看详情：" + link + "\n\n"
                + footerText;
        String html = html(safeNickname, safeContent, link, category, unsubscribeUrl, settingsUrl);
        return new RenderedMail(subject, text, html);
    }

    public static RenderedMail test(String nickname, String settingsUrl) {
        String safeNickname = nickname == null || nickname.isBlank() ? FALLBACK_NICKNAME : nickname.trim();
        String subject = SUBJECT_PREFIX + "邮件通知测试";
        String text = safeNickname + "，你好：\n\n"
                + "如果你收到这封邮件，说明邮件通道配置正确。\n\n"
                + "邮件设置：" + settingsUrl + "\n";
        String html = "<!doctype html><html lang=\"zh-CN\"><body style=\"margin:0;padding:24px;background:#f5f6f8;"
                + "font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;color:#1f2329;\">"
                + "<div style=\"max-width:560px;margin:0 auto;background:#ffffff;border:1px solid #e5e6eb;"
                + "border-radius:12px;padding:28px;\">"
                + "<h2 style=\"margin:0 0 16px;font-size:18px;color:#1f2329;\">繁星阁</h2>"
                + "<p style=\"margin:0 0 12px;font-size:14px;line-height:1.7;\">"
                + escape(safeNickname) + "，你好：</p>"
                + "<p style=\"margin:0 0 20px;font-size:14px;line-height:1.7;\">"
                + "如果你收到这封邮件，说明邮件通道配置正确。</p>"
                + "<p style=\"margin:0;font-size:12px;line-height:1.7;color:#86909c;\">"
                + "邮件设置：<a href=\"" + escape(settingsUrl) + "\" style=\"color:#165dff;\">"
                + escape(settingsUrl) + "</a></p>"
                + "</div></body></html>";
        return new RenderedMail(subject, text, html);
    }

    // ===== 第十九轮（邮件摘要投递）：通知摘要模板 =====

    public static RenderedMail digest(String nickname, String frequencyLabel,
                                      LocalDateTime periodStart, LocalDateTime periodEnd,
                                      int notificationCount, int actorCount, int groupCount,
                                      List<DigestMailGroup> groups, String link,
                                      String unsubscribeUrl, String settingsUrl) {
        return digest(nickname, frequencyLabel, periodStart, periodEnd, notificationCount, actorCount,
                groupCount, groups, link, unsubscribeUrl, settingsUrl, null);
    }

    /**
     * 带分组直达链接的摘要模板：baseUrl 非空时，把每组 {@code linkPath} 归一化为完整链接渲染
     * （HTML 中样本变为锚点、纯文本在样本行尾追加 URL）；非法路径不渲染链接，输出与旧签名完全一致。
     */
    public static RenderedMail digest(String nickname, String frequencyLabel,
                                      LocalDateTime periodStart, LocalDateTime periodEnd,
                                      int notificationCount, int actorCount, int groupCount,
                                      List<DigestMailGroup> groups, String link,
                                      String unsubscribeUrl, String settingsUrl, String baseUrl) {
        String safeNickname = nickname == null || nickname.isBlank() ? FALLBACK_NICKNAME : nickname.trim();
        String safeFrequency = frequencyLabel == null || frequencyLabel.isBlank() ? "定期" : frequencyLabel.trim();

        String rawSubject;
        if ("每周".equals(safeFrequency)) {
            String startStr = periodStart == null ? "—" : DIGEST_DATE_FORMAT.format(periodStart);
            String endStr = periodEnd == null ? "—" : DIGEST_DATE_FORMAT.format(periodEnd);
            rawSubject = SUBJECT_PREFIX + "你的每周通知摘要（" + startStr + " ~ " + endStr + "）";
        } else if ("每日".equals(safeFrequency)) {
            String endStr = periodEnd == null ? "—" : DIGEST_DATE_FORMAT.format(periodEnd);
            rawSubject = SUBJECT_PREFIX + "你的每日通知摘要（" + endStr + "）";
        } else {
            String endStr = periodEnd == null ? "—" : DIGEST_DATE_FORMAT.format(periodEnd);
            rawSubject = SUBJECT_PREFIX + "你的" + safeFrequency + "通知摘要（" + endStr + "）";
        }
        String subject = truncate(oneLine(rawSubject), SUBJECT_MAX_CODE_POINTS);

        List<DigestMailGroup> safeGroups = groups == null ? List.of() : groups;
        int effectiveGroupCount = groupCount <= 0 ? safeGroups.size() : groupCount;
        int displayLimit = Math.min(5, safeGroups.size());
        List<DigestMailGroup> displayGroups = safeGroups.subList(0, displayLimit);
        int rest = Math.max(0, effectiveGroupCount - 5);

        // ---------- 纯文本正文 ----------
        StringBuilder text = new StringBuilder();
        text.append(safeNickname).append("，你好：\n\n");
        text.append("这是你的").append(safeFrequency).append("通知摘要（")
                .append(formatDigestTime(periodStart)).append(" — ")
                .append(formatDigestTime(periodEnd)).append("）。\n");
        text.append("共 ").append(notificationCount).append(" 条未读通知");
        if (actorCount > 0) {
            text.append("，来自 ").append(actorCount).append(" 位用户");
        }
        text.append("，分属 ").append(effectiveGroupCount).append(" 类。\n\n");

        for (DigestMailGroup g : displayGroups) {
            String label = g == null || g.label() == null ? "" : oneLine(g.label());
            int count = g == null ? 0 : g.count();
            String rawSample = g == null ? null : g.sampleContent();
            String sample = rawSample == null || rawSample.isBlank() ? null : truncate(oneLine(rawSample), 80);
            String groupUrl = resolveGroupUrl(g == null ? null : g.linkPath(), baseUrl);
            text.append("· ").append(label).append(" ").append(count);
            if (sample != null) {
                text.append("：").append(sample);
            }
            if (groupUrl != null) {
                text.append(" 直达：").append(groupUrl);
            }
            text.append("\n");
        }
        if (rest > 0) {
            text.append("…… 另有 ").append(rest).append(" 类未展示\n");
        }
        text.append("\n查看完整摘要：").append(link == null ? "" : link).append("\n\n");
        text.append("你收到这封邮件是因为你开启了「通知摘要」邮件通知。\n");
        if (unsubscribeUrl != null && !unsubscribeUrl.isBlank()) {
            text.append("退订：").append(unsubscribeUrl).append("\n");
        }
        text.append("邮件设置：").append(settingsUrl == null ? "" : settingsUrl).append("\n");

        // ---------- HTML 正文 ----------
        StringBuilder html = new StringBuilder();
        html.append("<!doctype html><html lang=\"zh-CN\"><body style=\"margin:0;padding:24px;background:#f5f6f8;")
                .append("font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;color:#1f2329;\">")
                .append("<div style=\"max-width:560px;margin:0 auto;background:#ffffff;border:1px solid #e5e6eb;")
                .append("border-radius:12px;padding:28px;\">")
                .append("<h2 style=\"margin:0 0 16px;font-size:18px;color:#1f2329;\">繁星阁</h2>")
                .append("<p style=\"margin:0 0 12px;font-size:14px;line-height:1.7;\">")
                .append(escape(safeNickname)).append("，你好：</p>")
                .append("<p style=\"margin:0 0 12px;font-size:14px;line-height:1.7;\">")
                .append("这是你的").append(escape(safeFrequency)).append("通知摘要（")
                .append(escape(formatDigestTime(periodStart))).append(" — ")
                .append(escape(formatDigestTime(periodEnd))).append("）。</p>")
                .append("<p style=\"margin:0 0 16px;font-size:14px;line-height:1.7;\">")
                .append("共 ").append(notificationCount).append(" 条未读通知");
        if (actorCount > 0) {
            html.append("，来自 ").append(actorCount).append(" 位用户");
        }
        html.append("，分属 ").append(effectiveGroupCount).append(" 类。</p>");

        if (!displayGroups.isEmpty()) {
            html.append("<ul style=\"margin:0 0 20px;padding-left:20px;font-size:14px;line-height:1.8;\">");
            for (DigestMailGroup g : displayGroups) {
                String label = g == null || g.label() == null ? "" : oneLine(g.label());
                int count = g == null ? 0 : g.count();
                String rawSample = g == null ? null : g.sampleContent();
                String sample = rawSample == null || rawSample.isBlank() ? null : truncate(oneLine(rawSample), 80);
                String groupUrl = resolveGroupUrl(g == null ? null : g.linkPath(), baseUrl);
                html.append("<li><strong>").append(escape(label)).append("</strong> ").append(count);
                if (groupUrl != null && sample != null) {
                    html.append("：<a href=\"").append(escape(groupUrl))
                            .append("\" style=\"color:#165dff;text-decoration:none;\">")
                            .append(escape(sample)).append("</a>");
                } else if (sample != null) {
                    html.append("：").append(escape(sample));
                } else if (groupUrl != null) {
                    html.append("：<a href=\"").append(escape(groupUrl))
                            .append("\" style=\"color:#165dff;text-decoration:none;\">查看详情</a>");
                }
                html.append("</li>");
            }
            html.append("</ul>");
        }
        if (rest > 0) {
            html.append("<p style=\"margin:0 0 20px;font-size:13px;line-height:1.7;color:#86909c;\">")
                    .append("…… 另有 ").append(rest).append(" 类未展示</p>");
        }
        html.append("<p style=\"margin:0 0 24px;\"><a href=\"").append(escape(link == null ? "" : link)).append("\" ")
                .append("style=\"display:inline-block;padding:10px 20px;border-radius:8px;background:#165dff;")
                .append("color:#ffffff;text-decoration:none;font-size:14px;\">查看完整摘要</a></p>")
                .append("<p style=\"margin:0;padding-top:16px;border-top:1px solid #e5e6eb;font-size:12px;")
                .append("line-height:1.7;color:#86909c;\">")
                .append("你收到这封邮件是因为你开启了「通知摘要」邮件通知。 · <a href=\"")
                .append(escape(settingsUrl == null ? "" : settingsUrl)).append("\" style=\"color:#86909c;\">邮件设置</a>");
        if (unsubscribeUrl != null && !unsubscribeUrl.isBlank()) {
            html.append(" · <a href=\"").append(escape(unsubscribeUrl)).append("\" style=\"color:#86909c;\">退订</a>");
        }
        html.append("</p></div></body></html>");

        return new RenderedMail(subject, text.toString(), html.toString());
    }

    /**
     * 分组直达链接归一化：只接收 / 开头（且非 // 开头）的站内相对路径并拼接 baseUrl；
     * 空、外部绝对地址、伪协议等一律返回 null 不渲染链接，防开放重定向与协议相对跳转。
     */
    private static String resolveGroupUrl(String linkPath, String baseUrl) {
        if (linkPath == null || linkPath.isBlank() || baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        String path = linkPath.trim();
        if (!path.startsWith("/") || path.startsWith("//")) {
            return null;
        }
        return baseUrl + path;
    }

    // ===== 账号安全轮次：5 个事务性模板（只增不改；无退订链接，页脚口径与通知邮件不同） =====

    public static RenderedMail verifyEmail(String nickname, String link, LocalDateTime expiresAt,
                                           String settingsUrl) {
        return accountMail(nickname, "验证你的邮箱",
                "请在 " + formatTime(expiresAt) + "（北京时间）前点击下面的链接验证邮箱。",
                "验证邮箱", link,
                "如果这不是你本人的操作，请忽略这封邮件。", settingsUrl);
    }

    /**
     * 注册邮箱验证码：账号尚未创建，因此没有昵称、没有可点击链接，只有 6 位码。
     *
     * <p>码本身是纯数字，转义与长度都不构成风险，但仍走 {@link #accountMail} 统一骨架，
     * 保证页脚「账号安全邮件不可退订」口径与其它账号邮件一致。
     */
    public static RenderedMail registrationCode(String code, LocalDateTime expiresAt, String settingsUrl) {
        return accountMail(null, "注册验证码",
                "你的注册验证码是 " + code + "，请在 " + formatTime(expiresAt) + "（北京时间）前完成注册。",
                null, null,
                "验证码仅可使用一次，有效期内请勿转发或告知他人；如果这不是你本人的操作，请忽略这封邮件。",
                settingsUrl);
    }

    public static RenderedMail changeEmail(String nickname, String newEmail, String link,
                                           LocalDateTime expiresAt, String settingsUrl) {
        return accountMail(nickname, "确认更换邮箱",
                "请在 " + formatTime(expiresAt) + "（北京时间）前点击下面的链接，确认将邮箱更换为 "
                        + MailMask.maskEmail(newEmail) + "。",
                "确认更换", link,
                "如果这不是你本人的操作，请忽略这封邮件，你的邮箱不会被更换。", settingsUrl);
    }

    public static RenderedMail emailChanged(String nickname, String newEmail, LocalDateTime changedAt,
                                            String settingsUrl) {
        return accountMail(nickname, "你的邮箱已更换",
                "你的邮箱已于 " + formatTime(changedAt) + "（北京时间）更换为 "
                        + MailMask.maskEmail(newEmail) + "。",
                null, null,
                "如果这不是你本人的操作，请立即通过「忘记密码」重置密码并检查账号安全。", settingsUrl);
    }

    public static RenderedMail resetPassword(String nickname, String link, LocalDateTime expiresAt,
                                             String settingsUrl) {
        return accountMail(nickname, "重置密码",
                "请在 " + formatTime(expiresAt) + "（北京时间）前点击下面的链接重置密码。",
                "重置密码", link,
                "如果这不是你本人的操作，请忽略这封邮件，你的密码不会被更改。", settingsUrl);
    }

    public static RenderedMail passwordChanged(String nickname, LocalDateTime changedAt,
                                               String settingsUrl) {
        return accountMail(nickname, "你的密码已更改",
                "你的密码已于 " + formatTime(changedAt) + "（北京时间）更改。",
                null, null,
                "如果这不是你本人的操作，请立即通过「忘记密码」重置密码。", settingsUrl);
    }

    // ===== 以下为两步验证轮次新增（只增不改） =====

    public static RenderedMail twoFactorEnabled(String nickname, LocalDateTime enabledAt,
                                                String settingsUrl) {
        return accountMail(nickname, "两步验证已启用",
                "你的账号已于 " + formatTime(enabledAt) + "（北京时间）启用两步验证。",
                null, null,
                "如果这不是你本人的操作，请立即重置密码并检查账号安全。", settingsUrl);
    }

    public static RenderedMail twoFactorDisabled(String nickname, LocalDateTime disabledAt,
                                                 String settingsUrl) {
        return accountMail(nickname, "两步验证已关闭",
                "你的账号已于 " + formatTime(disabledAt) + "（北京时间）关闭两步验证。",
                null, null,
                "如果这不是你本人的操作，请立即重置密码并重新启用两步验证。", settingsUrl);
    }

    public static RenderedMail recoveryCodesRegenerated(String nickname, LocalDateTime regeneratedAt,
                                                        String settingsUrl) {
        return accountMail(nickname, "恢复码已重新生成",
                "你的两步验证恢复码已于 " + formatTime(regeneratedAt) + "（北京时间）重新生成。",
                null, null,
                "旧的恢复码已全部失效。如果这不是你本人的操作，请立即重置密码并检查账号安全。", settingsUrl);
    }

    public static RenderedMail accountDeletionConfirm(String nickname, String link,
                                                      LocalDateTime expiresAt, String settingsUrl) {
        return accountMail(nickname, "确认注销账号",
                "您好，您申请注销账号。点击链接确认：" + link + "。链接 24 小时内有效。",
                "确认注销", link,
                "若非本人操作请忽略并修改密码。", settingsUrl);
    }

    // ===== 以下为管理员账号安全轮次新增（只增不改） =====

    public static RenderedMail twoFactorResetByAdmin(String nickname, LocalDateTime resetAt,
                                                     String settingsUrl) {
        return accountMail(nickname, "两步验证已被管理员重置",
                "你的两步验证已于 " + formatTime(resetAt) + "（北京时间）被管理员重置，"
                        + "种子与恢复码已全部清空。",
                null, null,
                "如果这不是你本人的操作，请立即通过「忘记密码」重置密码并检查账号安全。", settingsUrl);
    }

    public static RenderedMail twoFactorRequiredByAdmin(String nickname, LocalDateTime requiredAt,
                                                        String settingsUrl) {
        return accountMail(nickname, "你的账号已被要求启用两步验证",
                "你的账号已于 " + formatTime(requiredAt) + "（北京时间）被管理员要求启用两步验证，"
                        + "下次登录时需要先完成两步验证注册才能进入。",
                null, null,
                "如果这不是你本人的操作，请立即通过「忘记密码」重置密码并检查账号安全。", settingsUrl);
    }

    public static RenderedMail forceLogoutByAdmin(String nickname, LocalDateTime revokedAt,
                                                  String settingsUrl) {
        return accountMail(nickname, "你的账号已被管理员强制下线",
                "你的全部登录会话已于 " + formatTime(revokedAt) + "（北京时间）被管理员下线，"
                        + "需要重新登录才能继续使用。",
                null, null,
                "如果这不是你本人的操作，请立即通过「忘记密码」重置密码并检查账号安全。", settingsUrl);
    }

    // ===== 以下为到期自动解封轮次新增（只增不改） =====

    /**
     * 封禁到期自动解除的唤醒邮件。
     *
     * <p>为什么走账号安全通道（{@code transactional=1}）而不是普通通知邮件：封禁期间用户
     * 无法登录，站内信看不到；普通通知邮件还受 {@code t_email_preference.enabled} 总开关
     * （默认关闭）与免打扰时段约束，等于「最需要触达的那封信被静音」。
     */
    public static RenderedMail accountUnbanned(String nickname, LocalDateTime unbannedAt, String settingsUrl) {
        return accountMail(nickname, "账号封禁已到期",
                "你的账号封禁已于 " + formatTime(unbannedAt) + "（北京时间）到期并自动恢复，现可正常登录使用。",
                null, null,
                "本次解除由系统按到期时间自动执行，无需你操作。如你并未被封禁，"
                        + "请通过「忘记密码」重置密码并检查账号安全。", settingsUrl);
    }

    // ===== 以下为申诉系统轮次新增（只增不改） =====

    /**
     * 封禁申诉结果邮件（通过 / 驳回）。
     *
     * <p>走账号安全通道（{@code transactional=1}、{@code category=SECURITY}、无退订链接）：
     * 封禁期间用户无法登录看站内信，且普通通知邮件受「邮件总开关」与免打扰约束——
     * 只有这条通道能保证「申诉结果」送达被封禁用户。
     *
     * @param appealLabel 申诉类型中文名（本通道固定「账号封禁」）
     * @param handleNote  驳回原因（通过时可为 null）
     */
    public static RenderedMail appealResolved(String nickname, boolean approved, String appealLabel,
                                              String handleNote, LocalDateTime resolvedAt,
                                              String settingsUrl) {
        String label = appealLabel == null || appealLabel.isBlank() ? "账号处罚" : appealLabel;
        String at = formatTime(resolvedAt);
        if (approved) {
            return accountMail(nickname, "你的账号申诉已通过",
                    "你的「" + label + "」申诉已于 " + at + "（北京时间）通过审核，"
                            + "账号相关状态已恢复，现可正常登录使用。",
                    null, null,
                    "如你仍无法登录，请通过「忘记密码」重置密码后重试；仍有问题可联系管理员。",
                    settingsUrl);
        }
        String reason = handleNote == null || handleNote.isBlank() ? "" : "原因：" + handleNote.trim() + "。";
        return accountMail(nickname, "你的账号申诉未通过",
                "你的「" + label + "」申诉已于 " + at + "（北京时间）审理完成，未通过审核。" + reason,
                null, null,
                "如对本结果有异议，可联系管理员进一步沟通。请遵守社区规范，避免再次违规。",
                settingsUrl);
    }

    // ===== 内部 =====
    private static String footerText(MailCategory category, String unsubscribeUrl, String settingsUrl) {
        if (category == MailCategory.SECURITY) {
            return "账号与安全类邮件在总开关开启时始终发送。\n邮件设置：" + settingsUrl;
        }
        String intro = "你收到这封邮件是因为你开启了「" + category.label() + "」邮件通知。\n";
        // 防御式：非可退订类别理论上不会传链接，但绝不能在正文里拼出「退订：null」
        if (unsubscribeUrl == null || unsubscribeUrl.isBlank()) {
            return intro + "邮件设置：" + settingsUrl;
        }
        return intro + "退订：" + unsubscribeUrl + "\n" + "邮件设置：" + settingsUrl;
    }

    private static String html(String nickname, String content, String link, MailCategory category,
                               String unsubscribeUrl, String settingsUrl) {
        String footer = category == MailCategory.SECURITY
                ? "账号与安全类邮件在总开关开启时始终发送。"
                : "你收到这封邮件是因为你开启了「" + escape(category.label()) + "」邮件通知。";
        String unsubscribe = category.isUnsubscribable() && unsubscribeUrl != null
                ? " · <a href=\"" + escape(unsubscribeUrl) + "\" style=\"color:#86909c;\">退订</a>"
                : "";
        return "<!doctype html><html lang=\"zh-CN\"><body style=\"margin:0;padding:24px;background:#f5f6f8;"
                + "font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;color:#1f2329;\">"
                + "<div style=\"max-width:560px;margin:0 auto;background:#ffffff;border:1px solid #e5e6eb;"
                + "border-radius:12px;padding:28px;\">"
                + "<h2 style=\"margin:0 0 16px;font-size:18px;color:#1f2329;\">繁星阁</h2>"
                + "<p style=\"margin:0 0 12px;font-size:14px;line-height:1.7;\">" + escape(nickname) + "，你好：</p>"
                + "<p style=\"margin:0 0 20px;font-size:14px;line-height:1.7;\">" + escape(content) + "</p>"
                + "<p style=\"margin:0 0 24px;\"><a href=\"" + escape(link) + "\" "
                + "style=\"display:inline-block;padding:10px 20px;border-radius:8px;background:#165dff;"
                + "color:#ffffff;text-decoration:none;font-size:14px;\">查看详情</a></p>"
                + "<p style=\"margin:0;padding-top:16px;border-top:1px solid #e5e6eb;font-size:12px;"
                + "line-height:1.7;color:#86909c;\">" + footer
                + " · <a href=\"" + escape(settingsUrl) + "\" style=\"color:#86909c;\">邮件设置</a>"
                + unsubscribe + "</p>"
                + "</div></body></html>";
    }

    /** 单行化：去 \r\n（防头注入）、合并连续空白 */
    private static String oneLine(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\r', ' ').replace('\n', ' ').trim().replaceAll("\\s{2,}", " ");
    }

    /** 按 code point 截断，末位用省略号；不会切碎 emoji / 代理对 */
    private static String truncate(String value, int maxCodePoints) {
        if (value == null) {
            return "";
        }
        int[] points = value.codePoints().toArray();
        if (points.length <= maxCodePoints) {
            return value;
        }
        return new String(points, 0, Math.max(maxCodePoints - 1, 0)) + "…";
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value == null ? "" : value);
    }

    /** 账号安全邮件页脚：与通知邮件的 footerText 口径不同，不复用 */
    private static final String ACCOUNT_FOOTER = "这是一封账号安全邮件，无法退订，也不受邮件通知开关影响。";

    private static final DateTimeFormatter ACCOUNT_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static final DateTimeFormatter DIGEST_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DIGEST_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private static String formatDigestTime(LocalDateTime time) {
        return time == null ? "—" : DIGEST_TIME_FORMAT.format(time);
    }

    /** 账号邮件统一骨架：link 为 null 表示纯通知（无按钮）；昵称 / 正文 / 链接全部转义 */
    private static RenderedMail accountMail(String nickname, String subject, String body,
                                            String buttonText, String link, String hint,
                                            String settingsUrl) {
        String safeNickname = nickname == null || nickname.isBlank() ? FALLBACK_NICKNAME : nickname.trim();
        boolean hasLink = link != null && !link.isBlank();

        StringBuilder text = new StringBuilder(safeNickname + "，你好：\n\n" + body + "\n\n");
        if (hasLink) {
            text.append(buttonText).append("：").append(link).append("\n\n");
        }
        text.append(hint).append("\n\n").append(ACCOUNT_FOOTER).append("\n账号安全：").append(settingsUrl);

        String html = "<!doctype html><html lang=\"zh-CN\"><body style=\"margin:0;padding:24px;background:#f5f6f8;"
                + "font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;color:#1f2329;\">"
                + "<div style=\"max-width:560px;margin:0 auto;background:#ffffff;border:1px solid #e5e6eb;"
                + "border-radius:12px;padding:28px;\">"
                + "<h2 style=\"margin:0 0 16px;font-size:18px;color:#1f2329;\">繁星阁</h2>"
                + "<p style=\"margin:0 0 12px;font-size:14px;line-height:1.7;\">"
                + escape(safeNickname) + "，你好：</p>"
                + "<p style=\"margin:0 0 20px;font-size:14px;line-height:1.7;\">" + escape(body) + "</p>"
                + (hasLink
                        ? "<p style=\"margin:0 0 24px;\"><a href=\"" + escape(link) + "\" "
                          + "style=\"display:inline-block;padding:10px 20px;border-radius:8px;background:#165dff;"
                          + "color:#ffffff;text-decoration:none;font-size:14px;\">" + escape(buttonText) + "</a></p>"
                          + "<p style=\"margin:0 0 20px;font-size:12px;line-height:1.7;color:#86909c;\">"
                          + "如果按钮无法点击，请复制下面的链接到浏览器打开：<br>"
                          + "<a href=\"" + escape(link) + "\" style=\"color:#165dff;word-break:break-all;\">"
                          + escape(link) + "</a></p>"
                        : "")
                + "<p style=\"margin:0 0 20px;font-size:14px;line-height:1.7;\">" + escape(hint) + "</p>"
                + "<p style=\"margin:0;padding-top:16px;border-top:1px solid #e5e6eb;font-size:12px;"
                + "line-height:1.7;color:#86909c;\">" + ACCOUNT_FOOTER
                + "<br>账号安全：<a href=\"" + escape(settingsUrl) + "\" style=\"color:#86909c;\">"
                + escape(settingsUrl) + "</a></p>"
                + "</div></body></html>";
        return new RenderedMail(SUBJECT_PREFIX + subject, text.toString(), html);
    }

    /** 账号邮件时间：只到分钟；null 显示「—」；不做时区转换（全站 Asia/Shanghai 本地时间口径） */
    private static String formatTime(LocalDateTime time) {
        return time == null ? "—" : ACCOUNT_TIME_FORMAT.format(time);
    }

    private MailTemplates() {
    }
}