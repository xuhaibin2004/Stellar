package com.stellarloft.content.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.util.SqlLikeSupport;
import com.stellarloft.content.config.TagProperties;
import com.stellarloft.content.converter.TagAliasConverter;
import com.stellarloft.content.converter.TagConverter;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.domain.service.TagNames;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.dto.TagUpdateRequest;
import com.stellarloft.content.entity.PostTag;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.entity.TagAlias;
import com.stellarloft.content.entity.TagFollow;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.TagAliasMapper;
import com.stellarloft.content.map.TagFollowMapper;
import com.stellarloft.content.map.TagMapper;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.vo.AdminTagResponse;
import com.stellarloft.content.vo.TagAliasItem;
import com.stellarloft.content.vo.TagRef;
import com.stellarloft.content.vo.TagResponse;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 标签服务实现。
 *
 * <p>标签治理轮次（V51）起承担三类职责：
 * <ol>
 *   <li><b>用户侧解析</b>（{@link #findOrCreateByNames(List, Set)}）：别名归一 → 停用拒绝 → 自动创建；</li>
 *   <li><b>后台治理</b>（新建 / 改名 / 启停 / 别名增删 / 删除空标签），全部先锁标签行再做 I1 双表校验；</li>
 *   <li><b>合并</b>：迁移帖子关系与别名、源标签名转别名、COUNT 重算计数、物理删除源标签。</li>
 * </ol>
 *
 * <p>标签关注轮次（V52）新增两处联动：合并时把源标签的关注者补插到目标（去重）并 COUNT 重算
 * {@code follower_count}；删除空标签时一并删除它的关注行。关注关系的读写本身在 {@code TagFollowService}，
 * 这里只负责「标签消失 / 合并」这两种必须同事务处理的场景。
 *
 * <p>不变量（设计文档 5.3）：
 * <ul>
 *   <li>I1 别名与标签名互斥：同一事务里同时查 {@code t_tag.name} 与 {@code t_tag_alias.alias}，
 *       再由两张表各自的唯一键兜底并发；跨表竞态窗口接受，靠运维巡检 SQL 兜底（不引入 {@code GET_LOCK}）。</li>
 *   <li>I2 别名只指规范标签：{@code tag_id} 只引用 {@code t_tag.id}，合并时整体改指向。</li>
 *   <li>I3 / I4 见 {@link #findOrCreateByNames(List, Set)}。</li>
 *   <li>I5 合并后源标签名自动成为目标标签的别名。</li>
 * </ul>
 * 日志只记 ID 与数量，不记标签名、搜索词与作者 ID。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TagServiceImpl implements TagService {

    /** 热门标签缓存命名空间；keyword 可能为空，用空串占位以保持键形态统一 */
    private static final String CACHE_NS_HOT = "tag:hot";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    /** 后台新建标签允许携带的别名上限（与 {@code TagCreateRequest#aliases} 的 @Size 一致） */
    private static final int MAX_CREATE_ALIASES = 10;

    private static final int ACTIVE = 1;
    private static final int INACTIVE = 0;

    private final TagMapper tagMapper;
    private final TagAliasMapper tagAliasMapper;
    private final TagFollowMapper tagFollowMapper;
    private final PostTagMapper postTagMapper;
    private final JsonCache cache;
    private final SensitiveContentGuard sensitiveContentGuard;
    private final TagProperties tagProperties;

    // ================================================================ 读路径

    @Override
    public List<TagResponse> listHot(int limit, String keyword) {
        String cacheKey = cache.versionedKey(CACHE_NS_HOT,
                limit + ":" + (keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT)));
        return cache.get(cacheKey, new TypeReference<List<TagResponse>>() {
                })
                .orElseGet(() -> {
                    List<TagResponse> tags = loadHot(limit, keyword);
                    cache.put(cacheKey, tags, CACHE_TTL);
                    return tags;
                });
    }

    /**
     * 热门 / 联想：只取启用标签（停用标签不出现在推荐位）。
     * 关键词清洗后为空时不过滤（联想场景退化为热门标签，可接受）。
     */
    private List<TagResponse> loadHot(int limit, String keyword) {
        String pattern = null;
        if (StringUtils.hasText(keyword)) {
            // 联想关键词同样剥离通配符
            String stripped = SqlLikeSupport.stripWildcards(keyword);
            if (!stripped.isEmpty()) {
                pattern = "%" + stripped + "%";
            }
        }
        return tagMapper.selectActiveHot(pattern, limit).stream()
                .map(TagServiceImpl::toResponse)
                .toList();
    }

    @Override
    public TagResponse getById(Long id) {
        return toResponse(requireById(id));
    }

    @Override
    public TagResponse getById(Long id, Long viewerId) {
        Tag tag = requireById(id);
        // 游客不查关注表：省一次 COUNT，也让「未登录 → following=null」成为确定行为而不是 false
        Boolean following = viewerId == null ? null
                : tagFollowMapper.countByUserAndTag(viewerId, id) > 0;
        return TagConverter.toResponse(tag, following);
    }

    @Override
    public Tag requireById(Long tagId) {
        return Optional.ofNullable(tagMapper.selectById(tagId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "标签不存在"));
    }

    @Override
    public Tag requireByIdForUpdate(Long tagId) {
        return Optional.ofNullable(tagMapper.selectByIdForUpdate(tagId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "标签不存在"));
    }

    @Override
    public Map<Long, Tag> findByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        List<Long> distinctIds = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        // 用 selectByIds（3.5.x 的抽象方法）：selectBatchIds 是它的 default 包装，mock 时拦不到
        return tagMapper.selectByIds(distinctIds).stream()
                .collect(Collectors.toMap(Tag::getId, Function.identity()));
    }

    // ================================================================ 用户侧解析（I3 / I4）

    @Override
    public List<TagRef> findOrCreateRefs(List<String> names) {
        return findOrCreateRefs(names, Set.of());
    }

    @Override
    public List<TagRef> findOrCreateRefs(List<String> names, Set<Long> retainableTagIds) {
        return findOrCreateByNames(names, retainableTagIds).stream().map(TagServiceImpl::toRef).toList();
    }

    @Override
    public Map<Long, TagRef> findRefsByIds(Collection<Long> ids) {
        Map<Long, TagRef> refs = new HashMap<>();
        findByIds(ids).forEach((id, tag) -> refs.put(id, toRef(tag)));
        return refs;
    }

    /** 实体 → 只读快照：只有 id 与名称，供 qa 关联标签使用 */
    private static TagRef toRef(Tag tag) {
        return TagConverter.toRef(tag);
    }

    @Override
    public List<Tag> findOrCreateByNames(List<String> names) {
        // 旧签名保持「强校验」语义：不允许保留任何已停用标签
        return findOrCreateByNames(names, Set.of());
    }

    @Override
    public List<Tag> findOrCreateByNames(List<String> names, Set<Long> retainableTagIds) {
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        Set<Long> retainable = retainableTagIds == null ? Set.of() : retainableTagIds;
        List<String> normalizedNames = TagNames.normalize(names, names.size());
        sensitiveContentGuard.assertClean(normalizedNames.toArray(String[]::new));

        // 1) 别名解析：命中的名字换成规范标签（别名只指 t_tag，不会形成链）。
        //    注意索引键：别名解析命中的是「输入文本 → 标签」，标签名索引键是标签自己的名字，两者不能混用，
        //    否则输入 js（别名）会去按 JavaScript（规范名）查而落空。
        Map<String, Tag> byLowerName = new HashMap<>();
        Map<String, Long> aliasTargets = resolveAliases(normalizedNames);
        Map<Long, Tag> canonicalTags = aliasTargets.isEmpty() ? Map.of() : findByIds(aliasTargets.values());
        // 2) 剩下的名字按名称查（匹配按数据库排序规则，大小写不敏感）
        List<String> plainNames = normalizedNames.stream()
                .filter(name -> !aliasTargets.containsKey(name.toLowerCase(Locale.ROOT)))
                .toList();
        findByNames(plainNames)
                .forEach(tag -> byLowerName.put(tag.getName().toLowerCase(Locale.ROOT), tag));

        // 3) 逐个解析 + 按 tagId 二次去重（js 与 JavaScript 会落到同一个标签，不去重会撞 uk_post_tag 且重复计数）
        LinkedHashMap<Long, Tag> resolved = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (String name : normalizedNames) {
            String key = name.toLowerCase(Locale.ROOT);
            Long aliasTargetId = aliasTargets.get(key);
            Tag tag = aliasTargetId != null ? canonicalTags.get(aliasTargetId) : byLowerName.get(key);
            if (tag == null) {
                missing.add(name);
                continue;
            }
            requireUsable(tag, retainable);
            resolved.putIfAbsent(tag.getId(), tag);
        }
        // 4) 仍不存在的名字：按配置自动创建，或提示从已有标签中选择
        if (!missing.isEmpty()) {
            if (!tagProperties.isAutoCreate()) {
                throw new BizException(ErrorCode.VALIDATION_FAILED,
                        "标签「" + missing.get(0) + "」不存在，请从已有标签中选择");
            }
            for (String name : missing) {
                Tag created = createTag(name);
                requireUsable(created, retainable);
                resolved.putIfAbsent(created.getId(), created);
            }
        }
        return List.copyOf(resolved.values());
    }

    /** 别名 → 标签 ID；key 统一小写（别名解析大小写不敏感由库排序规则保证，这里只做内存索引） */
    private Map<String, Long> resolveAliases(List<String> names) {
        if (names.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> targets = new HashMap<>();
        for (TagAlias alias : tagAliasMapper.selectByAliases(names)) {
            targets.put(alias.getAlias().toLowerCase(Locale.ROOT), alias.getTagId());
        }
        return targets;
    }

    /** I4：新内容不能用已停用标签；编辑时允许保留该内容原本就有的停用标签 */
    private static void requireUsable(Tag tag, Set<Long> retainableTagIds) {
        if (!tag.active() && !retainableTagIds.contains(tag.getId())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "标签「" + tag.getName() + "」已停用，请更换");
        }
    }

    // ================================================================ 计数

    @Override
    public void adjustPostCount(Long tagId, int delta) {
        tagMapper.adjustPostCount(tagId, delta);
        invalidateHotAfterCommit();
    }

    @Override
    public void adjustQuestionCount(Long tagId, int delta) {
        tagMapper.adjustQuestionCount(tagId, delta);
        invalidateHotAfterCommit();
    }

    @Override
    public void adjustFollowerCount(Long tagId, int delta) {
        tagMapper.adjustFollowerCount(tagId, delta);
        // followerCount 也在 TagResponse 里，热门缓存必须一起失效
        invalidateHotAfterCommit();
    }

    // ================================================================ 后台：分页 / 详情

    @Override
    public PageResult<TagResponse> adminPage(String keyword, int page, int pageSize) {
        // 旧签名：不限启停、只按名称匹配（保留给既有调用方，行为与改造前一致）
        LambdaQueryWrapper<Tag> wrapper = new LambdaQueryWrapper<>();
        boolean keywordProvided = StringUtils.hasText(keyword);
        String stripped = keywordProvided ? SqlLikeSupport.stripWildcards(keyword) : "";
        if (keywordProvided && stripped.isEmpty()) {
            return new PageResult<>(List.of(), 0, page, pageSize);
        }
        if (!stripped.isEmpty()) {
            wrapper.like(Tag::getName, stripped);
        }
        // 排序口径与 listHot 一致；last 为常量字符串，禁止拼接用户输入
        wrapper.last("ORDER BY (post_count + question_count) DESC, id ASC");
        Page<Tag> result = tagMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(result.getRecords().stream().map(TagServiceImpl::toResponse).toList(),
                (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PageResult<AdminTagResponse> adminPage(String keyword, Boolean active, int page, int pageSize) {
        String pattern = null;
        if (StringUtils.hasText(keyword)) {
            // 通配符按字面量剥离；清洗后为空（如输入 "%"）直接空页，避免 LIKE '%%' 放大结果
            String stripped = SqlLikeSupport.stripWildcards(keyword);
            if (stripped.isEmpty()) {
                return new PageResult<>(List.of(), 0, page, pageSize);
            }
            pattern = "%" + stripped + "%";
        }
        Integer activeFlag = active == null ? null : (active ? ACTIVE : INACTIVE);
        int total = tagMapper.countAdminPage(activeFlag, pattern);
        if (total == 0) {
            return new PageResult<>(List.of(), 0, page, pageSize);
        }
        int offset = (page - 1) * pageSize;
        List<Tag> records = tagMapper.selectAdminPage(activeFlag, pattern, offset, pageSize);
        // 别名批量加载（禁止 N+1）
        List<Long> tagIds = records.stream().map(Tag::getId).toList();
        Map<Long, List<TagAlias>> aliasesByTag = tagIds.isEmpty() ? Map.of()
                : tagAliasMapper.selectByTagIds(tagIds).stream()
                .collect(Collectors.groupingBy(TagAlias::getTagId, LinkedHashMap::new, Collectors.toList()));
        List<AdminTagResponse> list = records.stream()
                .map(tag -> TagConverter.toAdminResponse(tag, aliasesByTag.getOrDefault(tag.getId(), List.of())))
                .toList();
        return new PageResult<>(list, total, page, pageSize);
    }

    @Override
    public AdminTagResponse adminDetail(Long tagId) {
        Tag tag = requireById(tagId);
        return TagConverter.toAdminResponse(tag, listAliasEntities(tagId));
    }

    // ================================================================ 后台：新建 / 改名 / 启停

    @Override
    @Transactional
    public AdminTagResponse create(Long operatorId, TagCreateRequest request) {
        String name = requireSingleName(request.name(), "标签名不能为空");
        sensitiveContentGuard.assertClean(name);
        String description = trimToNull(request.description());
        List<String> aliases = TagNames.normalize(request.aliases(), MAX_CREATE_ALIASES);
        if (!aliases.isEmpty()) {
            sensitiveContentGuard.assertClean(aliases.toArray(String[]::new));
        }
        // 名称与别名、别名之间都不能重复（名称本身就是别名集合里的值也要拒绝）
        Set<String> seen = new LinkedHashSet<>();
        String lowerName = name.toLowerCase(Locale.ROOT);
        for (String alias : aliases) {
            if (alias.toLowerCase(Locale.ROOT).equals(lowerName)) {
                throw duplicateName();
            }
            if (!seen.add(alias.toLowerCase(Locale.ROOT))) {
                throw duplicateName();
            }
        }
        // I1：名称不能撞既有标签名或别名；别名同样要双表校验
        assertNameAvailable(name, null);
        for (String alias : aliases) {
            assertAliasAvailable(alias, null);
        }

        Tag tag = new Tag();
        tag.setName(name);
        tag.setDescription(description);
        tag.setPostCount(0);
        tag.setQuestionCount(0);
        tag.setIsActive(ACTIVE);
        try {
            tagMapper.insert(tag);
        } catch (DuplicateKeyException e) {
            // 并发创建同名标签：唯一键兜底
            throw new BizException(ErrorCode.DUPLICATE_RESOURCE, "标签名或别名已存在");
        }
        for (String alias : aliases) {
            insertAlias(tag.getId(), alias, TagAlias.SOURCE_MANUAL, null, operatorId);
        }
        invalidateHotAfterCommit();
        log.info("标签新建: tagId={}, operatorId={}, aliases={}", tag.getId(), operatorId, aliases.size());
        return TagConverter.toAdminResponse(requireById(tag.getId()), listAliasEntities(tag.getId()));
    }

    @Override
    @Transactional
    public TagResponse rename(Long tagId, String name) {
        // 旧签名：只改名，不保留旧名、不改简介（与改造前行为一致）
        return toResponse(requireById(update(tagId, new TagUpdateRequest(name, null, false)).id()));
    }

    @Override
    @Transactional
    public AdminTagResponse update(Long tagId, TagUpdateRequest request) {
        Tag tag = requireByIdForUpdate(tagId);
        String newName = requireSingleName(request.name(), "标签名不能为空");
        sensitiveContentGuard.assertClean(newName);
        String description = request.description() == null ? tag.getDescription()
                : trimToNull(request.description());
        String oldName = tag.getName();
        // 先按原文比较：只改大小写（如 java -> Java）属于改名，但要避免误删「同文本别名」等副作用
        boolean renamed = !oldName.equals(newName);
        // 名称确实变化且大小写不敏感地不同，才需要做 I1 校验（与自身名字大小写不同的同名不冲突）
        boolean nameChangedCaseInsensitively = !oldName.equalsIgnoreCase(newName);

        if (nameChangedCaseInsensitively) {
            // I1 前两步：名称不能撞其它标签名；也不能撞别名——但「新名恰好是本标签自己的别名」是合法输入，
            // 此时先删掉那个别名再改名（设计文档 5.5），否则改名后同一个词既是名字又是别名。
            assertNameNotUsedByOtherTag(newName, tagId);
            TagAlias ownAlias = findAlias(tagId, newName);
            if (ownAlias != null) {
                tagAliasMapper.deleteById(ownAlias.getId());
            } else {
                assertAliasAvailable(newName, null);
            }
        }

        // 旧名转别名只在「名称真的变了」时才有意义：只改大小写（java -> Java）时旧名与新名在
        // utf8mb4_0900_ai_ci 下是同一个词，插进去会造出「名称 == 别名」的行，破坏 I1
        // （create 路径明确拒绝别名等于自身名称）。这里按大小写不敏感比较判定。
        boolean keepOldAsAlias = nameChangedCaseInsensitively && Boolean.TRUE.equals(request.keepOldNameAsAlias());
        if (keepOldAsAlias) {
            // 旧名转别名前要过 I1：此刻旧名仍占着本标签的 t_tag.name 行（改名还没落库），
            // 所以按名字查时必须排除自身，否则会把「自己」当成冲突。
            assertAliasAvailable(oldName, null, tagId);
        }

        tag.setName(newName);
        tag.setDescription(description);
        try {
            tagMapper.updateById(tag);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.DUPLICATE_RESOURCE, "标签名或别名已存在");
        }
        if (keepOldAsAlias) {
            insertAlias(tagId, oldName, TagAlias.SOURCE_MANUAL, null, null);
        }
        invalidateHotAfterCommit();
        if (renamed) {
            log.info("标签改名: tagId={}, keepOldNameAsAlias={}", tagId, keepOldAsAlias);
        }
        return TagConverter.toAdminResponse(tag, listAliasEntities(tagId));
    }

    @Override
    @Transactional
    public AdminTagResponse setActive(Long tagId, boolean active) {
        Tag tag = requireByIdForUpdate(tagId);
        if (tag.active() != active) {
            // 幂等：重复设置同一状态不写库、不重复刷新更新时间
            tag.activate(active);
            tagMapper.updateById(tag);
            invalidateHotAfterCommit();
            log.info("标签启停: tagId={}, active={}", tagId, active);
        }
        return TagConverter.toAdminResponse(requireById(tagId), listAliasEntities(tagId));
    }

    // ================================================================ 后台：别名

    @Override
    public List<TagAliasItem> listAliases(Long tagId) {
        requireById(tagId);
        return TagAliasConverter.toItems(listAliasEntities(tagId));
    }

    @Override
    @Transactional
    public TagAliasItem addAlias(Long operatorId, Long tagId, String alias) {
        Tag tag = requireByIdForUpdate(tagId);
        String value = requireSingleName(alias, "别名不能为空");
        sensitiveContentGuard.assertClean(value);
        // 与自身名字相同没有意义；与其它标签名 / 别名冲突则是 I1 冲突
        if (tag.getName().equalsIgnoreCase(value)) {
            throw duplicateName();
        }
        assertAliasAvailable(value, null);
        assertNameAvailable(value, null);
        TagAlias saved = insertAlias(tagId, value, TagAlias.SOURCE_MANUAL, null, operatorId);
        invalidateHotAfterCommit();
        log.info("标签别名新增: tagId={}, aliasId={}, operatorId={}", tagId, saved.getId(), operatorId);
        return TagAliasConverter.toItem(saved);
    }

    @Override
    @Transactional
    public String removeAlias(Long tagId, Long aliasId) {
        requireByIdForUpdate(tagId);
        TagAlias alias = Optional.ofNullable(tagAliasMapper.selectById(aliasId))
                .filter(candidate -> Objects.equals(candidate.getTagId(), tagId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "别名不存在"));
        tagAliasMapper.deleteById(aliasId);
        invalidateHotAfterCommit();
        log.info("标签别名删除: tagId={}, aliasId={}", tagId, aliasId);
        return alias.getAlias();
    }

    // ================================================================ 后台：合并 / 删除

    /**
     * 合并（content 侧）：只处理帖子关系、关注关系、别名迁移、三个计数重算与 source 物理删除；
     * 问题的关联行属于 qa 模块（content 不得依赖 qa），由 qa 的
     * QuestionService.mergeTagRelations 在本方法之前先行迁移（moderation 编排，同一事务）。
     */
    @Override
    @Transactional
    public TagResponse merge(Long sourceTagId, Long targetTagId) {
        if (sourceTagId == null || sourceTagId.equals(targetTagId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能把标签合并到它自己");
        }
        Tag source = requireByIdForUpdate(sourceTagId);
        Tag target = requireById(targetTagId);
        // 目标必须启用：合并进去的内容会挂到停用标签上，用户无法再为它们选标签
        if (!target.active()) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "不能合并到已停用的标签");
        }

        // 1) target 已关联的帖子 ID 集合（去重判断用）
        Set<Long> targetPostIds = postTagMapper.selectList(new LambdaQueryWrapper<PostTag>()
                        .eq(PostTag::getTagId, targetTagId))
                .stream().map(PostTag::getPostId).collect(Collectors.toSet());

        // 2) 逐条补插 source 中缺失的帖子关系（ID 由雪花生成；与 target 重复的跳过）
        for (PostTag relation : postTagMapper.selectList(new LambdaQueryWrapper<PostTag>()
                .eq(PostTag::getTagId, sourceTagId))) {
            if (!targetPostIds.contains(relation.getPostId())) {
                PostTag merged = new PostTag();
                merged.setPostId(relation.getPostId());
                merged.setTagId(targetTagId);
                postTagMapper.insert(merged);
            }
        }

        // 3) 删除 source 的全部帖子关联行
        postTagMapper.delete(new LambdaQueryWrapper<PostTag>().eq(PostTag::getTagId, sourceTagId));

        // 3.1) 关注关系迁移（V52）：目标已有的关注者不重复插入（否则撞 uk_tag_follow 回滚整笔合并），
        //      源标签的关注行整体删除。必须在删除 source 标签行之前做，避免出现指向不存在标签的关注行。
        Set<Long> targetFollowerIds = new HashSet<>(tagFollowMapper.selectUserIdsByTag(targetTagId));
        for (Long followerId : tagFollowMapper.selectUserIdsByTag(sourceTagId)) {
            if (targetFollowerIds.contains(followerId)) {
                continue;
            }
            TagFollow moved = new TagFollow();
            moved.setUserId(followerId);
            moved.setTagId(targetTagId);
            tagFollowMapper.insert(moved);
        }
        tagFollowMapper.deleteByTagId(sourceTagId);

        // 4) I2：source 原有的别名整体改指向 target（别名不会形成链）
        tagAliasMapper.moveToTag(sourceTagId, targetTagId);

        // 5) COUNT 重算 target 三个计数（帖子 / 问题 / 关注人数；不用增量，防历史漂移）
        tagMapper.recountAllCounts(targetTagId);

        // 6) 物理删除 source（t_tag 无 deleted 列）；合并后旧标签 ID 的 URL 返回 404
        tagMapper.deleteById(sourceTagId);

        // 7) I5：源标签名自动成为 target 的别名（必须先删 t_tag 行再插，否则 uk 与 uk_tag_alias 的口径会打架）。
        //    源标签名此刻已空出；若并发下被别的标签抢注，唯一键冲突会回滚整个合并事务，语义安全。
        insertAlias(targetTagId, source.getName(), TagAlias.SOURCE_MERGE, sourceTagId, null);

        invalidateHotAfterCommit();
        log.info("标签合并(content 侧): sourceTagId={}, targetTagId={}", sourceTagId, targetTagId);
        return toResponse(requireById(targetTagId));
    }

    @Override
    @Transactional
    public void deleteIfEmpty(Long tagId) {
        Tag tag = Optional.ofNullable(tagMapper.selectByIdForUpdate(tagId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "标签不存在"));
        if (tagMapper.hasContentRelations(tagId)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "标签下仍有内容，请先合并");
        }
        // 别名先删：否则别名会指向一个不存在的标签，用户输入时归一结果悬空
        tagAliasMapper.deleteByTagId(tagId);
        // 关注行一并删除（V52）：标签都没了，关注关系只会变成无人可读的孤儿行
        tagFollowMapper.deleteByTagId(tagId);
        // 物理删除（孤立标签保留口径之外的显式管理动作）
        tagMapper.deleteById(tagId);
        invalidateHotAfterCommit();
        log.info("空标签删除: tagId={}", tagId);
    }

    // ================================================================ 内部辅助

    private List<Tag> findByNames(Collection<String> names) {
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        // uk_name 在 utf8mb4_0900_ai_ci 下比较不区分大小写，IN 查询天然大小写不敏感
        return tagMapper.selectByNames(names);
    }

    private Tag createTag(String name) {
        Tag tag = new Tag();
        tag.setName(name);
        tag.setPostCount(0);
        tag.setQuestionCount(0);
        tag.setIsActive(ACTIVE);
        try {
            tagMapper.insert(tag);
            invalidateHotAfterCommit();
            return tag;
        } catch (DuplicateKeyException e) {
            // 并发创建同名标签：唯一键兜底后重查（大小写不敏感匹配）
            log.info("标签并发创建冲突，重查兜底: name={}", name);
            return Optional.ofNullable(tagMapper.selectOne(new LambdaQueryWrapper<Tag>().eq(Tag::getName, name)))
                    .orElseThrow(() -> new BizException(ErrorCode.INTERNAL_ERROR, "标签创建失败"));
        }
    }

    /** I1 标签名一侧：名称不能撞既有标签名，也不能撞任何别名 */
    private void assertNameAvailable(String name, Long excludeTagId) {
        if (tagMapper.countByName(name, excludeTagId) > 0) {
            throw duplicateName();
        }
        if (tagAliasMapper.countByAlias(name, null) > 0) {
            throw duplicateName();
        }
    }

    /** 只校验标签名一侧（不校验别名）：改名时新名可能恰好是本标签自己的别名，需先判断再决定 */
    private void assertNameNotUsedByOtherTag(String name, Long excludeTagId) {
        if (tagMapper.countByName(name, excludeTagId) > 0) {
            throw duplicateName();
        }
    }

    /** I1 别名一侧：别名不能撞既有别名，也不能撞任何标签名 */
    private void assertAliasAvailable(String alias, Long excludeAliasId) {
        assertAliasAvailable(alias, excludeAliasId, null);
    }

    /**
     * I1 别名一侧（带标签名排除）：改名把旧名转成别名时，旧名此刻仍是本标签的名字，
     * 按标签名查必须排除该标签。
     */
    private void assertAliasAvailable(String alias, Long excludeAliasId, Long excludeTagId) {
        if (tagAliasMapper.countByAlias(alias, excludeAliasId) > 0) {
            throw duplicateName();
        }
        if (tagMapper.countByName(alias, excludeTagId) > 0) {
            throw duplicateName();
        }
    }

    private TagAlias insertAlias(Long tagId, String alias, String source, Long mergedFromTagId, Long createdBy) {
        TagAlias entity = new TagAlias();
        entity.setAlias(alias);
        entity.setTagId(tagId);
        entity.setSource(source);
        entity.setMergedFromTagId(mergedFromTagId);
        entity.setCreatedBy(createdBy);
        try {
            tagAliasMapper.insert(entity);
            return entity;
        } catch (DuplicateKeyException e) {
            // 并发下另一个请求先占了同一个别名
            throw duplicateName();
        }
    }

    /**
     * 该标签名下文本相同的别名。
     *
     * <p>I1 的语义是「同一个字符串要么是名字、要么是别名」，因此这里按<b>大小写不敏感</b>比较：
     * 别名 {@code js} 与本标签改名为 {@code JS} 冲突，改名时必须先把该别名删掉。
     */
    private TagAlias findAlias(Long tagId, String alias) {
        return tagAliasMapper.selectList(new LambdaQueryWrapper<TagAlias>()
                        .eq(TagAlias::getTagId, tagId))
                .stream()
                .filter(candidate -> candidate.getAlias().equalsIgnoreCase(alias))
                .findFirst().orElse(null);
    }

    private List<TagAlias> listAliasEntities(Long tagId) {
        return tagAliasMapper.selectList(new LambdaQueryWrapper<TagAlias>()
                .eq(TagAlias::getTagId, tagId)
                .orderByAsc(TagAlias::getId));
    }

    /** 单个名称：复用 TagNames 的 trim / 长度校验（≤20），再要求非空 */
    private static String requireSingleName(String raw, String emptyMessage) {
        List<String> normalized = TagNames.normalize(List.of(raw == null ? "" : raw), 1);
        if (normalized.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, emptyMessage);
        }
        return normalized.get(0);
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }

    private static BizException duplicateName() {
        return new BizException(ErrorCode.DUPLICATE_RESOURCE, "标签名或别名已存在");
    }

    static TagResponse toResponse(Tag tag) {
        return TagConverter.toResponse(tag);
    }

    private void invalidateHotAfterCommit() {
        cache.bumpVersionAfterCommit(CACHE_NS_HOT);
    }
}
