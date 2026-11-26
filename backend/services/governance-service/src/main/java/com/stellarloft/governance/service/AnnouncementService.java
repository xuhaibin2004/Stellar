package com.stellarloft.governance.service;

import com.stellarloft.governance.vo.AdminAnnouncementItem;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.governance.dto.AnnouncementSaveRequest;
import com.stellarloft.common.api.PageResult;

import java.util.List;

/**
 * 站内公告服务（审核运营轮次新增）。
 *
 * <p>边界：公告是管理员内容，<b>不过敏感词</b>；不推送站内通知、不做定时发布、无已读统计。
 * 审计动作（ANNOUNCEMENT_*）与动作同事务写入 t_moderation_log（announcement → moderation 合法方向）。
 */
public interface AnnouncementService {

    // ===== 公开（游客可读，仅 PUBLISHED）=====

    /** 公开列表：PUBLISHED，is_pinned DESC → published_at DESC → id DESC */
    PageResult<AnnouncementListItem> pagePublished(int page, int pageSize);

    /** 最新公告（首页横幅）：limit 1-5，同上排序 */
    List<AnnouncementListItem> latest(int limit);

    /** 公开详情：仅 PUBLISHED（草稿/归档/已删 → 20004） */
    AnnouncementDetail getPublished(Long id);

    // ===== 后台（仅 ADMIN）=====

    /** 后台分页：status=ALL|DRAFT|PUBLISHED|ARCHIVED（默认 ALL），created_at 倒序 */
    PageResult<AdminAnnouncementItem> adminPage(String status, int page, int pageSize);

    /** 新建：落 DRAFT，返回后台项 */
    AdminAnnouncementItem create(Long operatorId, AnnouncementSaveRequest request);

    /** 编辑：全量覆盖标题/正文/级别/置顶；不改状态；PUBLISHED 编辑保留原 published_at */
    AdminAnnouncementItem update(Long operatorId, Long id, AnnouncementSaveRequest request);

    /** 发布：DRAFT/ARCHIVED → PUBLISHED，published_at=now（归档重发也刷新）；重复发布幂等 */
    AdminAnnouncementItem publish(Long operatorId, Long id);

    /** 归档：PUBLISHED → ARCHIVED，published_at 保留；DRAFT 归档 → 20005；重复归档幂等 */
    AdminAnnouncementItem archive(Long operatorId, Long id);

    /** 逻辑删除 */
    void delete(Long operatorId, Long id);
}