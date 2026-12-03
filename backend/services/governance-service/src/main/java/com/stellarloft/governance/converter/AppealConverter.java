package com.stellarloft.governance.converter;

import com.stellarloft.governance.entity.Appeal;
import com.stellarloft.governance.vo.AdminAppealDetailResponse;
import com.stellarloft.governance.vo.AdminAppealItem;
import com.stellarloft.governance.vo.AppealCreatedResponse;
import com.stellarloft.governance.vo.AppealDetailResponse;
import com.stellarloft.governance.vo.AppealItem;
import com.stellarloft.identity.api.UserBrief;

import java.util.List;
import java.util.Map;

/**
 * Appeal 的 Entity ↔ VO 转换。
 *
 * <p>{@code evidenceUrls} 的 {@code String(JSON) ↔ List<String>} 转换<b>不在这里</b>：
 * 静态工具类无法注入 {@code ObjectMapper}，也不该为了两个字段引入 Jackson 依赖。
 * Service 负责解析 / 序列化，本类只接收已解析的 {@code List<String>}（可为 null）。
 */
public final class AppealConverter {

    private AppealConverter() {
    }

    public static AppealCreatedResponse toCreated(Appeal appeal) {
        return new AppealCreatedResponse(appeal.getId(), appeal.getStatus(), appeal.getCreatedAt());
    }

    public static AppealItem toItem(Appeal appeal, List<String> evidenceUrls) {
        return new AppealItem(
                appeal.getId(),
                appeal.getAppealType(),
                appeal.getTargetType(),
                appeal.getTargetId(),
                appeal.getContextId(),
                appeal.getTargetTitle(),
                appeal.getReason(),
                evidenceUrls,
                appeal.getStatus(),
                appeal.getHandleNote(),
                appeal.getRestorationStatus(),
                appeal.getHandledAt(),
                appeal.getCreatedAt());
    }

    public static AppealDetailResponse toDetail(Appeal appeal, List<String> evidenceUrls) {
        return new AppealDetailResponse(
                appeal.getId(),
                appeal.getAppealType(),
                appeal.getTargetType(),
                appeal.getTargetId(),
                appeal.getContextId(),
                appeal.getTargetTitle(),
                appeal.getOriginReason(),
                appeal.getReason(),
                evidenceUrls,
                appeal.getStatus(),
                appeal.getHandleNote(),
                appeal.getRestorationStatus(),
                appeal.getHandledAt(),
                appeal.getCreatedAt());
    }

    public static AdminAppealItem toAdminItem(Appeal appeal, Map<Long, UserBrief> briefs) {
        return new AdminAppealItem(
                appeal.getId(),
                toSummary(briefs.get(appeal.getApplicantId()), appeal.getApplicantId()),
                appeal.getAppealType(),
                appeal.getTargetType(),
                appeal.getTargetId(),
                appeal.getContextId(),
                appeal.getTargetTitle(),
                appeal.getStatus(),
                appeal.getRestorationStatus(),
                appeal.getHandledBy() == null
                        ? null
                        : toSummary(briefs.get(appeal.getHandledBy()), appeal.getHandledBy()),
                appeal.getHandledAt(),
                appeal.getHandleNote(),
                appeal.getCreatedAt());
    }

    public static AdminAppealDetailResponse toAdminDetail(Appeal appeal, Map<Long, UserBrief> briefs,
                                                          List<String> evidenceUrls,
                                                          boolean ownershipVerified, boolean targetGone) {
        AdminAppealDetailResponse.OriginLog originLog = appeal.getOriginLogId() == null
                && appeal.getOriginOperatorId() == null
                && appeal.getOriginReason() == null
                ? null
                : new AdminAppealDetailResponse.OriginLog(appeal.getOriginLogId(),
                        appeal.getOriginOperatorId(), appeal.getOriginReason());
        return new AdminAppealDetailResponse(
                appeal.getId(),
                toSummary(briefs.get(appeal.getApplicantId()), appeal.getApplicantId()),
                appeal.getAppealType(),
                appeal.getTargetType(),
                appeal.getTargetId(),
                appeal.getContextId(),
                appeal.getTargetTitle(),
                appeal.getReason(),
                evidenceUrls,
                appeal.getStatus(),
                appeal.getRestorationStatus(),
                originLog,
                ownershipVerified,
                targetGone,
                appeal.getHandledBy() == null
                        ? null
                        : toSummary(briefs.get(appeal.getHandledBy()), appeal.getHandledBy()),
                appeal.getHandledAt(),
                appeal.getHandleNote(),
                appeal.getCreatedAt());
    }

    /** 用户摘要：brief 缺失（已注销 / 远端降级）时只留 id，绝不编造昵称 */
    public static AdminAppealItem.UserSummary toSummary(UserBrief brief, Long fallbackId) {
        return brief == null
                ? new AdminAppealItem.UserSummary(fallbackId, null, null)
                : new AdminAppealItem.UserSummary(brief.id(), brief.nickname(), brief.avatarUrl());
    }
}
