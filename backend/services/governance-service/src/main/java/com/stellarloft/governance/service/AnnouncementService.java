package com.stellarloft.governance.service;

import com.stellarloft.governance.vo.AdminAnnouncementItem;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.governance.vo.AnnouncementPopupItem;
import com.stellarloft.governance.vo.AnnouncementReadStatsResponse;
import com.stellarloft.governance.dto.AnnouncementSaveRequest;
import com.stellarloft.governance.dto.AnnouncementScheduleRequest;
import com.stellarloft.common.api.PageResult;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 站内公告服务（审核运营轮次新增；公告运营轮次起支持定时发布与已读 / 强制弹窗）。
 *
 * <p>边界：公告是管理员内容，<b>不过敏感词</b>；弹窗不写 t_notification 扩散，
 * 经 Outbox + SSE 全站广播，离线用户由 pendingPopups 查权威库兜底；
 * 公开列表缓存只存游客骨架，用户已读态在内存拼装。已读统计不区分到访次数（每人一行）。
 * 审计动作（ANNOUNCEMENT_*）与动作同事务写入 t_moderation_log（announcement → moderation 合法方向）。
 */
public interface AnnouncementService {

    // ===== 公开（游客可读；已读态按登录用户拼装）=====

    /**
     * 公开列表：PUBLISHED，is_pinned DESC → published_at DESC → id DESC。
     * viewerId 非空时为列表项拼装 isRead / acknowledged（游客为 null，缓存不写入用户态）。
     */
    PageResult<AnnouncementListItem> pagePublished(int page, int pageSize, Long viewerId);

    /** 最新公告（首页横幅）：limit 1-5，同上排序，已读态拼装语义同列表 */
    List<AnnouncementListItem> latest(int limit, Long viewerId);

    /** 公开详情：仅 PUBLISHED（草稿 / 排期 / 归档 / 已删 → 20004），已读态拼装语义同列表 */
    AnnouncementDetail getPublished(Long id, Long viewerId);

    // ===== 公开（需登录）=====

    /** 标记已读：幂等（唯一键冲突吞掉）；仅 PUBLISHED 可读（其余 → 20004） */
    void markRead(Long userId, Long id);

    /** 登录用户待确认强制弹窗：PUBLISHED + forcePopup + 弹窗窗口内且未确认，置顶优先，最多 5 条 */
    List<AnnouncementPopupItem> pendingPopups(Long userId);

    /** 确认强制弹窗：缺记录先补已读行再确认；重复确认保留最早确认时间 */
    void acknowledge(Long userId, Long id);

    // ===== 后台（仅 ADMIN）=====

    /** 后台分页：status=ALL|DRAFT|SCHEDULED|PUBLISHED|ARCHIVED（默认 ALL），created_at 倒序 */
    PageResult<AdminAnnouncementItem> adminPage(String status, int page, int pageSize);

    /** 新建：落 DRAFT，返回后台项 */
    AdminAnnouncementItem create(Long operatorId, AnnouncementSaveRequest request);

    /** 编辑：全量覆盖标题/正文/级别/置顶/弹窗策略；不改状态；PUBLISHED 编辑保留原 published_at */
    AdminAnnouncementItem update(Long operatorId, Long id, AnnouncementSaveRequest request);

    /** 发布：DRAFT/SCHEDULED(提前发布，清空排期)/ARCHIVED → PUBLISHED，published_at=now（归档重发也刷新）；重复发布幂等 */
    AdminAnnouncementItem publish(Long operatorId, Long id);

    /** 归档：PUBLISHED → ARCHIVED，published_at 保留；DRAFT 归档 → 20005；重复归档幂等 */
    AdminAnnouncementItem archive(Long operatorId, Long id);

    /** 逻辑删除 */
    void delete(Long operatorId, Long id);

    /** 设置定时发布：DRAFT / SCHEDULED（调整时间）/ ARCHIVED → SCHEDULED；已发布 → 20005 */
    AdminAnnouncementItem schedule(Long operatorId, Long id, AnnouncementScheduleRequest request);

    /** 撤销定时发布：SCHEDULED → DRAFT 并清空排期；已到点被自动发布 → 20005 */
    AdminAnnouncementItem cancelSchedule(Long operatorId, Long id);

    /** 已读统计：readCount / acknowledgedCount（公告不存在 → 20004） */
    AnnouncementReadStatsResponse readStats(Long id);

    // ===== 内部（定时任务 / 账号注销）=====

    /**
     * 到点发布单条公告（独立短事务 REQUIRES_NEW）：条件更新影响 1 行者为唯一赢家，
     * 赢家写 ANNOUNCEMENT_AUTO_PUBLISH 审计（操作人=系统约定 ID 0）并发弹窗事件；输家返回 false。
     *
     * @param id  公告 ID
     * @param now 扫描时间戳（来自任务的固定 Clock）
     * @return 是否由本次调用发布成功
     */
    boolean publishDueById(Long id, LocalDateTime now);

    /** 账号注销清理：物理删除该用户全部公告已读 / 弹窗确认记录（幂等） */
    void purgeUserData(Long userId);
}
