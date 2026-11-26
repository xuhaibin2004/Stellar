package com.stellarloft.mail.converter;

import com.stellarloft.common.util.MailMask;
import com.stellarloft.mail.entity.EmailSuppression;
import com.stellarloft.mail.vo.EmailSuppressionAdminItem;
import com.stellarloft.mail.vo.EmailSuppressionResponse;

/**
 * EmailSuppression 的 Entity → VO 转换。
 *
 * <p>后台列表必须脱敏：明文邮箱不出 Converter。
 */
public final class EmailSuppressionConverter {

    private EmailSuppressionConverter() {
    }

    public static EmailSuppressionResponse toVo(EmailSuppression row) {
        if (row == null) {
            return new EmailSuppressionResponse(false, null, null);
        }
        return new EmailSuppressionResponse(true, row.getReason(), row.getCreatedAt());
    }

    public static EmailSuppressionAdminItem toAdminItem(EmailSuppression row) {
        return new EmailSuppressionAdminItem(
                row.getId(),
                MailMask.maskEmail(row.getEmail()),
                row.getUserId(),
                row.getReason(),
                row.getOutboxId(),
                row.getCreatedAt());
    }
}
