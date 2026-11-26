package com.stellarloft.governance.converter;

import com.stellarloft.governance.entity.Report;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.governance.vo.ReportCreatedResponse;
import com.stellarloft.governance.vo.ReportItem;
import com.stellarloft.identity.api.UserBrief;

import java.util.Map;

/** Report 的 Entity ↔ VO 转换。 */
public final class ReportConverter {

    private ReportConverter() {
    }

    public static ReportCreatedResponse toCreated(Report report) {
        return new ReportCreatedResponse(report.getId(), report.getStatus(), report.getCreatedAt());
    }

    public static ReportItem toItem(Report report) {
        return new ReportItem(report.getId(), report.getTargetType(), report.getTargetId(), report.getContextId(),
                report.getTargetTitle(), report.getReason(), report.getDescription(), report.getStatus(),
                report.getHandleNote(), report.getHandledAt(), report.getCreatedAt());
    }

    public static AdminReportItem toAdminItem(Report report, Map<Long, UserBrief> briefs) {
        UserBrief author = report.getTargetAuthorId() == null ? null : briefs.get(report.getTargetAuthorId());
        AdminReportItem.TargetAuthor targetAuthor = author == null
                ? (report.getTargetAuthorId() == null ? null
                        : new AdminReportItem.TargetAuthor(report.getTargetAuthorId(), null, null, null))
                : new AdminReportItem.TargetAuthor(author.id(), author.nickname(), author.avatarUrl(), author.role());
        return new AdminReportItem(
                report.getId(),
                report.getTargetType(),
                report.getTargetId(),
                report.getContextId(),
                report.getTargetTitle(),
                targetAuthor,
                toSummary(briefs.get(report.getReporterId()), report.getReporterId()),
                report.getReason(),
                report.getDescription(),
                report.getStatus(),
                report.getHandledBy() == null ? null : toSummary(briefs.get(report.getHandledBy()), report.getHandledBy()),
                report.getHandledAt(),
                report.getHandleNote(),
                report.getCreatedAt());
    }

    public static AdminReportItem.UserSummary toSummary(UserBrief brief, Long fallbackId) {
        return brief == null
                ? new AdminReportItem.UserSummary(fallbackId, null, null)
                : new AdminReportItem.UserSummary(brief.id(), brief.nickname(), brief.avatarUrl());
    }
}
