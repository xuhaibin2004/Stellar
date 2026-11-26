package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.TagRef;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.content.entity.Tag;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import com.stellarloft.common.api.BizException;

/**
 * 标签服务：仅 content 模块内部协作。
 */
public interface TagService {

    /**
     * 热门标签：按「帖子数 + 问题数」降序、id 升序稳定排序。
     *
     * <p>问答域轮次起排序口径变化：此前只按 post_count，现在两种内容合并计入，
     * 否则只在问答里出现的技术标签永远进不了热门（口径变化已记录在 docs 与自查报告）。
     *
     * @param limit   数量上限（1-50，调用方校验）
     * @param keyword 联想关键词（可空；LIKE 匹配，通配符剥离）
     */
    List<TagResponse> listHot(int limit, String keyword);

    /** 标签详情；不存在抛 20004「标签不存在」 */
    TagResponse getById(Long id);

    /** 校验标签存在并返回实体（tagId 过滤用）；不存在抛 20004「标签不存在」 */
    Tag requireById(Long tagId);

    /** 批量取标签（列表组装用，禁止 N+1），按 id 索引 */
    Map<Long, Tag> findByIds(Collection<Long> ids);

    /**
     * 按名称取既有标签，缺失的自动创建（并发下唯一键冲突后重查兜底）。
     * 名称应已由调用方 trim；匹配按数据库排序规则（大小写不敏感）。
     */
    List<Tag> findOrCreateByNames(List<String> names);

    // ===== 以下为阶段 1 契约层新增（只增不改）：同候选但不持有标签实体的模块（qa）改用只读快照 =====

    /** 同 {@link #findOrCreateByNames(List)}，返回只读快照 {@link TagRef} 列表（顺序一致） */
    List<TagRef> findOrCreateRefs(List<String> names);

    /** 同 {@link #findByIds(Collection)}，返回只读快照 {@link TagRef}，按 id 索引 */
    Map<Long, TagRef> findRefsByIds(Collection<Long> ids);

    /** 原子调整标签关联帖子数（delta=+1/-1，结果不为负） */
    void adjustPostCount(Long tagId, int delta);

    /** 原子调整标签关联问题数（delta=+1/-1，结果不为负），供问答域调用 */
    void adjustQuestionCount(Long tagId, int delta);

    // ===== 以下为审核运营轮次新增（只增不改；管理动作的审计由 moderation 侧 TaxonomyAdminService 写入）=====

    /**
     * 后台标签分页：按 post_count + question_count 降序、id 升序；keyword 匹配名称
     * （通配符按字面量剥离，全空白不过滤）。
     */
    PageResult<TagResponse> adminPage(String keyword, int page, int pageSize);

    /**
     * 改名：≤20 字符；与其他标签重名（DB 大小写不敏感）→ 409/20007「标签名已存在」。
     *
     * @throws com.stellarloft.common.api.BizException 参数 10001；重名 20007；不存在 20004
     */
    TagResponse rename(Long tagId, String name);

    /**
     * 合并标签（content 侧）：迁移帖子关系、按 COUNT 重算 target 两个计数、物理删除 source
     * （t_tag 无 deleted 列；合并后旧标签 ID 的 URL 返回 404）。
     * 问题的关联行由 qa 的 QuestionService.mergeTagRelations 先行迁移（编排方：moderation，同一事务）。
     *
     * @throws com.stellarloft.common.api.BizException 自合并 10001；不存在 20004
     */
    TagResponse merge(Long sourceTagId, Long targetTagId);

    /**
     * 删除空标签（post_count + question_count = 0）；非空 → 409/20005「标签下仍有内容，请先合并」。
     */
    void deleteIfEmpty(Long tagId);
}
