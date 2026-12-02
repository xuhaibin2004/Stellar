package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.dto.TagUpdateRequest;
import com.stellarloft.content.vo.AdminTagResponse;
import com.stellarloft.content.vo.TagAliasItem;
import com.stellarloft.content.vo.TagRef;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.content.entity.Tag;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.stellarloft.common.api.BizException;

/**
 * 标签服务：仅 content 模块内部协作。
 *
 * <p>标签治理轮次（V51）起标签分「启用 / 停用」两种状态，并且可以有别名：
 * <ul>
 *   <li><b>停用 ≠ 删除</b>：停用后不出现在热门与联想、新内容不能选，但既有内容与
 *       {@code GET /api/tags/{id}} 照常可访问（与 {@code t_board.is_active} 同口径）；</li>
 *   <li><b>别名归一到规范标签</b>：用户输入别名时自动换成对应标签，不新建标签；</li>
 *   <li><b>命名空间互斥</b>：同一个字符串要么是某个标签的名字，要么是某个标签的别名。</li>
 * </ul>
 *
 * <p>标签关注轮次（V52）起多了一个冗余计数 {@code follower_count}（见 {@link #adjustFollowerCount}）；
 * 关注关系本身由 {@code TagFollowService} 负责，本接口只在合并 / 删除时联动维护它。
 */
public interface TagService {

    /**
     * 热门标签：只含启用标签，按「帖子数 + 问题数」降序、id 升序稳定排序。
     *
     * <p>问答域轮次起排序口径变化：此前只按 post_count，现在两种内容合并计入，
     * 否则只在问答里出现的技术标签永远进不了热门（口径变化已记录在 docs 与自查报告）。
     *
     * @param limit   数量上限（1-50，调用方校验）
     * @param keyword 联想关键词（可空；LIKE 匹配，通配符剥离）
     */
    List<TagResponse> listHot(int limit, String keyword);

    /** 标签详情；不存在抛 20004「标签不存在」；停用标签照常返回（{@code active=false}） */
    TagResponse getById(Long id);

    /**
     * 标签详情（带查看者，标签关注轮次 V52 新增）：在 {@link #getById(Long)} 的基础上回显
     * {@code following}；游客（{@code viewerId == null}）不查关注表，{@code following} 为 {@code null}。
     */
    TagResponse getById(Long id, Long viewerId);

    /** 校验标签存在并返回实体（tagId 过滤用）；不存在抛 20004「标签不存在」；不校验启停 */
    Tag requireById(Long tagId);

    /** 事务内锁定标签行（管理写操作先锁行再做双表唯一性校验） */
    Tag requireByIdForUpdate(Long tagId);

    /** 批量取标签（列表组装用，禁止 N+1），按 id 索引 */
    Map<Long, Tag> findByIds(Collection<Long> ids);

    /**
     * 按名称取既有标签，缺失的自动创建（并发下唯一键冲突后重查兜底）。
     * 名称应已由调用方 trim；匹配按数据库排序规则（大小写不敏感）。
     *
     * <p>等价于 {@link #findOrCreateByNames(List, Set)} 传空集合：<b>强校验</b>，
     * 命中已停用标签会抛 409/20005。
     */
    List<Tag> findOrCreateByNames(List<String> names);

    /**
     * 创建 / 编辑内容时解析标签（设计文档 5.4）：
     * <ol>
     *   <li>归一化 + 敏感词校验；</li>
     *   <li>别名解析：命中 {@code t_tag_alias} 的名字换成规范标签；</li>
     *   <li>剩下的名字按名称查标签；</li>
     *   <li>按 tagId 二次去重（同时输入 {@code js} 与 {@code JavaScript} 只保留一个）；</li>
     *   <li>已停用且不在 {@code retainableTagIds} 里 → 409/20005；</li>
     *   <li>仍不存在的名字：{@code stellar.content.tag.auto-create=true} 时自动创建，
     *       否则 400/10001「标签「xxx」不存在，请从已有标签中选择」。</li>
     * </ol>
     *
     * @param retainableTagIds 编辑场景传该内容当前已关联的标签 ID（允许保留已停用的旧标签）；
     *                         新建 / 草稿发布 / 驳回重提传空集合
     */
    List<Tag> findOrCreateByNames(List<String> names, Set<Long> retainableTagIds);

    // ===== 以下为阶段 1 契约层新增（只增不改）：同候选但不持有标签实体的模块（qa）改用只读快照 =====

    /** 同 {@link #findOrCreateByNames(List)}，返回只读快照 {@link TagRef} 列表（顺序一致） */
    List<TagRef> findOrCreateRefs(List<String> names);

    /** 同 {@link #findOrCreateByNames(List, Set)}，返回只读快照 {@link TagRef} 列表（顺序一致） */
    List<TagRef> findOrCreateRefs(List<String> names, Set<Long> retainableTagIds);

    /** 同 {@link #findByIds(Collection)}，返回只读快照 {@link TagRef}，按 id 索引 */
    Map<Long, TagRef> findRefsByIds(Collection<Long> ids);

    /** 原子调整标签关联帖子数（delta=+1/-1，结果不为负） */
    void adjustPostCount(Long tagId, int delta);

    /** 原子调整标签关联问题数（delta=+1/-1，结果不为负），供问答域调用 */
    void adjustQuestionCount(Long tagId, int delta);

    /**
     * 原子调整关注人数（delta=+1/-1，结果不为负；标签关注轮次 V52 新增）。
     *
     * <p>只在关注关系真的写入 / 删除后调用；顺带失效热门标签缓存（{@code followerCount} 也在
     * {@link TagResponse} 里，不失效会让热门列表最多 10 分钟显示旧值）。
     */
    void adjustFollowerCount(Long tagId, int delta);

    // ===== 以下为审核运营轮次新增（只增不改；管理动作的审计由 moderation 侧 TaxonomyAdminService 写入）=====

    /**
     * 后台标签分页：按 post_count + question_count 降序、id 升序；keyword 匹配名称。
     * 保留旧签名，等价于不限启停且只按名称匹配的 {@link #adminPage(String, Boolean, int, int)}。
     */
    PageResult<TagResponse> adminPage(String keyword, int page, int pageSize);

    /**
     * 后台标签分页（标签治理轮次扩展）：按 post_count + question_count 降序、id 升序；
     * keyword 同时匹配名称与别名（通配符按字面量剥离，全空白不过滤）；
     * {@code active} 为 null 表示不限启停。
     */
    PageResult<AdminTagResponse> adminPage(String keyword, Boolean active, int page, int pageSize);

    /** 后台单条标签详情（含别名） */
    AdminTagResponse adminDetail(Long tagId);

    /**
     * 改名：≤20 字符；与其他标签重名或与别名冲突（DB 大小写不敏感）→ 409/20007。
     * 保留旧签名，等价于不改简介、不保留旧名为别名。
     *
     * @throws com.stellarloft.common.api.BizException 参数 10001；重名 20007；不存在 20004
     */
    TagResponse rename(Long tagId, String name);

    /**
     * 新建标签（启用状态）；名称与别名都要通过 {@code TagNames}、敏感词与 I1 校验。
     *
     * @throws BizException 名称 / 别名非法 10001；重名 20007
     */
    AdminTagResponse create(Long operatorId, TagCreateRequest request);

    /**
     * 改名 / 改简介：{@code keepOldNameAsAlias=true} 时把旧名保留为别名；
     * 新名恰好是本标签自己的别名时先删该别名再改名（I1）。
     *
     * @throws BizException 名称非法 10001；重名或撞别名 20007；不存在 20004
     */
    AdminTagResponse update(Long tagId, TagUpdateRequest request);

    /**
     * 启用 / 停用标签（幂等）。停用后前台不推荐、新内容不可选，既有内容仍可访问。
     *
     * @throws BizException 不存在 20004
     */
    AdminTagResponse setActive(Long tagId, boolean active);

    /** 列出某标签的别名（按 ID 升序）；标签不存在 → 20004 */
    List<TagAliasItem> listAliases(Long tagId);

    /**
     * 新增别名：与任何标签名 / 其它别名冲突 → 409/20007。
     *
     * @throws BizException 别名非法 10001；冲突 20007；标签不存在 20004
     */
    TagAliasItem addAlias(Long operatorId, Long tagId, String alias);

    /**
     * 删除别名；别名不存在或不属于该标签 → 404/20004。
     *
     * @return 被删除的别名文本（审计 detail 用）
     */
    String removeAlias(Long tagId, Long aliasId);

    /**
     * 合并标签（content 侧）：迁移帖子关系与源标签的全部别名、把源标签名写成目标标签的别名、
     * 按 COUNT 重算 target 的帖子 / 问题 / 关注人数三个计数、物理删除 source（t_tag 无 deleted 列；
     * 合并后旧标签 ID 的 URL 返回 404）。源标签的关注者会去重后补插到目标标签（V52）。
     * 问题的关联行由 qa 的 QuestionService.mergeTagRelations 先行迁移（编排方：moderation，同一事务）。
     *
     * @throws com.stellarloft.common.api.BizException 自合并 10001；不存在 20004；目标已停用 20005
     */
    TagResponse merge(Long sourceTagId, Long targetTagId);

    /**
     * 删除空标签（post_count + question_count = 0）；非空 → 409/20005「标签下仍有内容，请先合并」。
     * 删除标签时一并删除它的别名与关注行（V52）。
     */
    void deleteIfEmpty(Long tagId);
}
