package com.stellarloft.identity.converter;

import com.stellarloft.identity.api.ExportStatus;
import com.stellarloft.identity.entity.AccountExport;
import com.stellarloft.identity.vo.AccountExportRequestResponse;
import com.stellarloft.identity.vo.AccountExportStatusResponse;

/** AccountExport 的 Entity → VO 转换。 */
public final class AccountExportConverter {

    private AccountExportConverter() {
    }

    public static AccountExportRequestResponse toRequest(AccountExport row) {
        return new AccountExportRequestResponse(row.getId(), row.getStatus());
    }

    public static AccountExportStatusResponse toStatus(AccountExport row) {
        if (row == null) {
            return new AccountExportStatusResponse(null, null, null, null, null, null, false);
        }
        boolean downloadable = ExportStatus.COMPLETED.equals(row.getStatus()) && row.getFilePath() != null;
        String error = ExportStatus.FAILED.equals(row.getStatus()) ? row.getError() : null;
        return new AccountExportStatusResponse(row.getId(), row.getStatus(), row.getFileSize(),
                error, row.getCreatedAt(), row.getCompletedAt(), downloadable);
    }
}
