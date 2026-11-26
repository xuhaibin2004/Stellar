package com.stellarloft.mail.converter;

import com.stellarloft.mail.domain.service.MailMessage;
import com.stellarloft.mail.entity.EmailOutbox;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * EmailOutbox → MailMessage 的转换。
 *
 * <p>RFC 8058 一键退订头只在这里拼装；oneClickUrl 为 NULL 的存量行保持旧单 URL 形状。
 */
public final class EmailOutboxConverter {

    private EmailOutboxConverter() {
    }

    public static MailMessage toMessage(EmailOutbox row, String from) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (row.getUnsubscribeUrl() != null && !row.getUnsubscribeUrl().isBlank()) {
            String oneClick = row.getOneClickUrl();
            boolean hasOneClick = oneClick != null && !oneClick.isBlank();
            headers.put("List-Unsubscribe", hasOneClick
                    ? "<" + row.getUnsubscribeUrl() + ">, <" + oneClick + ">"
                    : "<" + row.getUnsubscribeUrl() + ">");
            if (hasOneClick) {
                headers.put("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
            }
        }
        return new MailMessage(from, row.getToEmail(), row.getSubject(),
                row.getBodyText(), row.getBodyHtml(), headers);
    }
}
