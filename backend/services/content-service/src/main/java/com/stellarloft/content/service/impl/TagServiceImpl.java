package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.content.converter.TagConverter;
import com.stellarloft.content.vo.TagRef;
import com.stellarloft.content.vo.TagResponse;
import com.stellarloft.content.entity.PostTag;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.TagMapper;
import com.stellarloft.content.service.TagService;
import com.stellarloft.common.util.SqlLikeSupport;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.domain.service.TagNames;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Collection;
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
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TagServiceImpl implements TagService {

    /** 热门标签缓存命名空间；keyword 可能为空，用空串占位以保持键形态统一 */
    private static final String CACHE_NS_HOT = "tag:hot";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private final TagMapper tagMapper;
    private final PostTagMapper postTagMapper;
    private final JsonCache cache;
    private final SensitiveContentGuard sensitiveContentGuard;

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

    private List<TagResponse> loadHot(int limit, String keyword) {
        LambdaQueryWrapper<Tag> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            // 联想关键词同样剥离通配符；清洗后为空则不过滤（联想场景退化为热门标签，可接受）
            String stripped = SqlLikeSupport.stripWildcards(keyword);
            if (!stripped.isEmpty()) {
                wrapper.like(Tag::getName, stripped);
            }
        }
        // 排序口径：帖子数 + 问题数（问答域轮次起合并计入，否则只在问答里出现的标签进不了热门）。
        // 两列相加无法用 Lambda 表达式表达，这里用 last 拼接；limit 已由 Controller 校验为 1-50 的 int，拼接安全。
        return tagMapper.selectList(wrapper.last(
                        "ORDER BY (post_count + question_count) DESC, id ASC LIMIT " + limit))
                .stream()
                .map(TagServiceImpl::toResponse)
                .toList();
    }

    @Override
    public TagResponse getById(Long id) {
        return toResponse(requireById(id));
    }

    @Override
    public Tag requireById(Long tagId) {
        return Optional.ofNullable(tagMapper.selectById(tagId))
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
        return tagMapper.selectBatchIds(distinctIds).stream()
                .collect(Collectors.toMap(Tag::getId, Function.identity()));
    }

    @Override
    public List<TagRef> findOrCreateRefs(List<String> names) {
        return findOrCreateByNames(names).stream().map(TagServiceImpl::toRef).toList();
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
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        List<String> normalizedNames = TagNames.normalize(names, names.size());
        sensitiveContentGuard.assertClean(normalizedNames.toArray(String[]::new));
        // 名称匹配按数据库排序规则（大小写不敏感），这里统一按小写索引
        Map<String, Tag> byLowerName = findByNames(normalizedNames).stream()
                .collect(Collectors.toMap(tag -> tag.getName().toLowerCase(Locale.ROOT), Function.identity(), (a, b) -> a));
        List<Tag> result = new ArrayList<>(normalizedNames.size());
        for (String name : normalizedNames) {
            Tag tag = byLowerName.get(name.toLowerCase(Locale.ROOT));
            if (tag == null) {
                tag = createTag(name);
            }
            result.add(tag);
        }
        return result;
    }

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

    // ===== 审核运营轮次新增：标签管理 =====

    @Override
    public PageResult<TagResponse> adminPage(String keyword, int page, int pageSize) {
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
    @Transactional
    public TagResponse rename(Long tagId, String name) {
        Tag tag = requireById(tagId);
        // 复用既有长度校验（≤20、去空）；normalize 单元素列表返回去重后的名称
        List<String> normalized = TagNames.normalize(List.of(name), 1);
        if (normalized.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "标签名不能为空");
        }
        String newName = normalized.get(0);
        sensitiveContentGuard.assertClean(newName);
        Tag duplicate = tagMapper.selectOne(new LambdaQueryWrapper<Tag>().eq(Tag::getName, newName));
        if (duplicate != null && !duplicate.getId().equals(tagId)) {
            // uk_name 在 utf8mb4_0900_ai_ci 下大小写不敏感，eq 即可命中重名
            throw new BizException(ErrorCode.DUPLICATE_RESOURCE, "标签名已存在");
        }
        tag.setName(newName);
        try {
            tagMapper.updateById(tag);
        } catch (DuplicateKeyException e) {
            // 并发重命名兜底
            throw new BizException(ErrorCode.DUPLICATE_RESOURCE, "标签名已存在");
        }
        invalidateHotAfterCommit();
        return toResponse(tag);
    }

    /**
     * 合并（content 侧）：只处理帖子关系、两个计数重算与 source 物理删除；
     * 问题的关联行属于 qa 模块（content 不得依赖 qa），由 qa 的
     * QuestionService.mergeTagRelations 在本方法之前先行迁移（moderation 编排，同一事务）。
     */
    @Override
    @Transactional
    public TagResponse merge(Long sourceTagId, Long targetTagId) {
        if (sourceTagId == null || sourceTagId.equals(targetTagId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能把标签合并到它自己");
        }
        Tag source = requireById(sourceTagId);
        Tag target = requireById(targetTagId);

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

        // 4) COUNT 重算 target 两个计数（不用增量，防历史漂移）；问题计数 SQL 按 §7.7 口径 JOIN t_question；
        //    待审/未通过内容的关联行迁移但计数不涨（取舍见 README）
        tagMapper.recountPostCount(targetTagId);
        tagMapper.recountQuestionCount(targetTagId);

        // 5) 物理删除 source（t_tag 无 deleted 列）；合并后旧标签 ID 的 URL 返回 404
        tagMapper.deleteById(sourceTagId);
        invalidateHotAfterCommit();
        log.info("标签合并(content 侧): source={}, sourceName={}, target={}, targetName={}",
                sourceTagId, source.getName(), targetTagId, target.getName());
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
        // 物理删除（孤立标签保留口径之外的显式管理动作）
        tagMapper.deleteById(tagId);
        invalidateHotAfterCommit();
        log.info("空标签删除: tagId={}, name={}", tagId, tag.getName());
    }

    private List<Tag> findByNames(Collection<String> names) {
        if (names == null || names.isEmpty()) {
            return List.of();
        }
        // uk_name 在 utf8mb4_0900_ai_ci 下比较不区分大小写，IN 查询天然大小写不敏感
        return tagMapper.selectList(new LambdaQueryWrapper<Tag>().in(Tag::getName, names));
    }

    private Tag createTag(String name) {
        Tag tag = new Tag();
        tag.setName(name);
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

    static TagResponse toResponse(Tag tag) {
        return TagConverter.toResponse(tag);
    }

    private void invalidateHotAfterCommit() {
        cache.bumpVersionAfterCommit(CACHE_NS_HOT);
    }
}
