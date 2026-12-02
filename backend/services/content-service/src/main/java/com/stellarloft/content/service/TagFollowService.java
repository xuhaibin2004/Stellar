package com.stellarloft.content.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.TagFollowResponse;
import com.stellarloft.content.vo.TagResponse;

import java.util.List;

/**
 * 标签关注服务（标签关注轮次 V52 新增）。
 *
 * <p>三条口径：
 * <ul>
 *   <li><b>幂等</b>：重复关注 / 重复取关都返回成功，且 {@code followerCount} 不漂移；</li>
 *   <li><b>上限</b>：{@code TagFollow.MAX_FOLLOWING = 100}，第 101 个 → 409/20005；已关注的标签
 *       不占新名额（先判「是否已关注」再判上限）；</li>
 *   <li><b>读扩散</b>：关注只写关系表，不向 {@code t_notification} 写扩散；关注流在列表查询时实时拼
 *       {@code EXISTS} 条件（见 {@link #followingActiveTagIds}）。</li>
 * </ul>
 */
public interface TagFollowService {

    /**
     * 关注标签（幂等）。
     *
     * @throws com.stellarloft.common.api.BizException 账号非 ACTIVE 10005；标签不存在 20004；
     *                                                 标签已停用 20005；超过上限 20005
     */
    TagFollowResponse follow(Long userId, Long tagId);

    /**
     * 取关标签（幂等）：标签不存在时同样返回成功（{@code followerCount=0}），
     * 这样重复点击或标签被管理员删除后清理关注都不会报错。已停用标签允许取关。
     *
     * @throws com.stellarloft.common.api.BizException 账号非 ACTIVE 10005
     */
    TagFollowResponse unfollow(Long userId, Long tagId);

    /**
     * 我关注的标签（按关注时间倒序）。
     *
     * <p><b>包含已停用标签</b>（带 {@code active=false}）：否则用户看不到、也就无法取关一个被停用的标签。
     * 每项 {@code following} 恒为 {@code true}。
     */
    PageResult<TagResponse> pageFollowing(Long userId, int page, int pageSize);

    /**
     * 关注流过滤用：我关注的<b>启用</b>标签 ID（停用标签不参与匹配）。
     *
     * <p>调用方（帖子 / 问题列表）用它拼参数绑定的 {@code EXISTS (... tag_id IN ({0},{1},...))}；
     * 返回空列表表示「关注了 0 个可用标签」，调用方应直接返回空页而不查库。
     * {@code userId == null}（游客）同样返回空列表，不发 SQL。
     */
    List<Long> followingActiveTagIds(Long userId);
}
