package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.converter.TagConverter;
import com.stellarloft.content.converter.TagFollowConverter;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.entity.TagFollow;
import com.stellarloft.content.map.TagFollowMapper;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.vo.TagFollowResponse;
import com.stellarloft.content.vo.TagResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 标签关注服务实现（V52）。
 *
 * <p>写路径的两个关键取舍（设计文档 7.3）：
 * <ol>
 *   <li><b>先锁后判上限</b>：{@code SELECT tag_id ... WHERE user_id = ? FOR UPDATE} 让同一用户的并发关注
 *       串行化（InnoDB RR 下对 {@code user_id} 索引区间加 next-key 锁），彻底避开「先查后插」的 TOCTOU。
 *       锁的是本域表 {@code t_tag_follow}，不碰 {@code t_user}，不会与 identity 的关注 / 拉黑写路径交叉死锁；</li>
 *   <li><b>只有真的写成功才动计数</b>：插入撞 {@code uk_tag_follow} 视为已关注（不加计数），
 *       删除影响行数为 1 才 -1。计数是冗余列，合并与账号清理另有 COUNT 重算兜底。</li>
 * </ol>
 *
 * <p>日志只记用户 ID / 标签 ID / 计数，不记标签名。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TagFollowServiceImpl implements TagFollowService {

    private final TagFollowMapper tagFollowMapper;
    private final TagService tagService;
    private final UserFacade userService;

    @Override
    @Transactional
    public TagFollowResponse follow(Long userId, Long tagId) {
        // 账号状态：DISABLED / BANNED → 403/10005；禁言不影响关注管理（不调 assertCanCreateContent）
        userService.requireActiveUser(userId);
        Tag tag = tagService.requireById(tagId);
        if (!tag.active()) {
            // 停用标签既不该出现在推荐位，也不该被新关注（与「新内容不能选停用标签」同口径）
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED,
                    "标签「" + tag.getName() + "」已停用，不能关注");
        }

        // 行锁 + 当前已关注的标签 ID 一次拿到：既做幂等判定，也做上限判定
        List<Long> followedTagIds = tagFollowMapper.selectTagIdsByUserForUpdate(userId);
        if (followedTagIds.contains(tagId)) {
            // 幂等：已关注时直接回显当前计数，不加计数、也不占用新名额（否则满 100 时重复关注会误报超限）
            return TagFollowConverter.toResponse(tagId, true, tag.getFollowerCount());
        }
        if (followedTagIds.size() >= TagFollow.MAX_FOLLOWING) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED,
                    "最多关注 " + TagFollow.MAX_FOLLOWING + " 个标签");
        }

        TagFollow relation = new TagFollow();
        relation.setUserId(userId);
        relation.setTagId(tagId);
        try {
            tagFollowMapper.insert(relation);
        } catch (DuplicateKeyException e) {
            // 并发下另一请求先插入成功：按已关注处理，不重复加计数
            log.info("标签关注并发冲突，按已关注处理: tagId={}, userId={}", tagId, userId);
            return TagFollowConverter.toResponse(tagId, true, tagService.requireById(tagId).getFollowerCount());
        }
        tagService.adjustFollowerCount(tagId, 1);
        Integer followerCount = tagService.requireById(tagId).getFollowerCount();
        log.info("标签关注: tagId={}, userId={}, followerCount={}", tagId, userId, followerCount);
        return TagFollowConverter.followed(relation, followerCount);
    }

    @Override
    @Transactional
    public TagFollowResponse unfollow(Long userId, Long tagId) {
        userService.requireActiveUser(userId);
        // 不校验标签是否存在 / 是否停用：幂等取关，标签被删除或停用后用户仍要能清理掉这条关注
        int removed = tagFollowMapper.deleteByUserAndTag(userId, tagId);
        if (removed == 1) {
            tagService.adjustFollowerCount(tagId, -1);
        }
        // findByIds 不抛 20004（requireById 会），标签已不存在时按 0 回显
        Tag tag = tagService.findByIds(List.of(tagId)).get(tagId);
        Integer followerCount = tag == null ? 0 : tag.getFollowerCount();
        log.info("标签取关: tagId={}, userId={}, removed={}, followerCount={}",
                tagId, userId, removed, followerCount);
        return TagFollowConverter.toResponse(tagId, false, followerCount);
    }

    @Override
    public PageResult<TagResponse> pageFollowing(Long userId, int page, int pageSize) {
        int total = tagFollowMapper.countByUserId(userId);
        if (total == 0) {
            return new PageResult<>(List.of(), 0, page, pageSize);
        }
        int offset = (page - 1) * pageSize;
        List<TagResponse> list = tagFollowMapper.selectFollowingTags(userId, offset, pageSize).stream()
                // 这一页本身就是「我关注的」，following 恒为 true（含已停用标签，方便前端直接给取关按钮）
                .map(tag -> TagConverter.toResponse(tag, true))
                .toList();
        return new PageResult<>(list, total, page, pageSize);
    }

    @Override
    public List<Long> followingActiveTagIds(Long userId) {
        if (userId == null) {
            // 游客：不发 SQL，调用方据此直接返回空页
            return List.of();
        }
        return tagFollowMapper.selectActiveTagIdsByUser(userId);
    }
}
