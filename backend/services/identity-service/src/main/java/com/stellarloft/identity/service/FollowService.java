package com.stellarloft.identity.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.vo.FollowResultResponse;
import com.stellarloft.identity.vo.FollowUserResponse;
import com.stellarloft.common.api.BizException;

/**
 * 关注服务：关注 / 取消关注 / 粉丝列表 / 关注列表。
 *
 * <p>关注关系放在 user 模块内：这样 content / qa 只需要通过 UserService 拿关注关系
 * （listFolloweeIds / isFollowing），不必反向依赖一个「关注模块」。
 */
public interface FollowService {

    /**
     * 关注用户。
     *
     * <p>幂等：已关注时直接返回当前状态，不重复计数、不重复通知。
     *
     * @throws com.stellarloft.common.api.BizException 目标不存在(20004)；目标非 ACTIVE(10005)；
     *                                                   关注自己或超过 500 上限(10001)
     */
    FollowResultResponse follow(Long followerId, Long followeeId);

    /**
     * 取消关注（幂等：未关注也返回成功状态）。
     * 删除成功时被关注者粉丝数 -1、当前用户关注数 -1；不回收历史通知。
     *
     * @throws com.stellarloft.common.api.BizException 目标不存在(20004)
     */
    FollowResultResponse unfollow(Long followerId, Long followeeId);

    /** 粉丝列表（游客可读）：按关注时间倒序 */
    PageResult<FollowUserResponse> pageFollowers(Long userId, int page, int pageSize);

    /** 粉丝列表（带查看者）：存在性校验优先，非本人查看时双向拉黑即 403，并过滤查看者的拉黑关系 */
    PageResult<FollowUserResponse> pageFollowers(Long userId, int page, int pageSize, Long viewerId);

    /** 关注列表（游客可读）：按关注时间倒序 */
    PageResult<FollowUserResponse> pageFollowing(Long userId, int page, int pageSize);

    /** 关注列表（带查看者）：存在性校验优先，非本人查看时双向拉黑即 403，并过滤查看者的拉黑关系 */
    PageResult<FollowUserResponse> pageFollowing(Long userId, int page, int pageSize, Long viewerId);
}
