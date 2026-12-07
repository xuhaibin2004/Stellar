import { del, get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  BlockedUserItem,
  BlockResultResponse,
  FollowResultResponse,
  FollowUserResponse,
} from '@/types/social';

/** 关注用户。 */
export function followUser(userId: Id) {
  return post<FollowResultResponse>(`/api/users/${userId}/follow`);
}

/** 取消关注用户。 */
export function unfollowUser(userId: Id) {
  return del<FollowResultResponse>(`/api/users/${userId}/follow`);
}

/** 用户粉丝列表（游客可读；存在拉黑限制时返回 403）。 */
export function listFollowers(userId: Id, page = 1, pageSize = 10) {
  return get<PageResult<FollowUserResponse>>(`/api/users/${userId}/followers`, {
    page,
    pageSize,
  });
}

/** 用户关注列表（游客可读；存在拉黑限制时返回 403）。 */
export function listFollowing(userId: Id, page = 1, pageSize = 10) {
  return get<PageResult<FollowUserResponse>>(`/api/users/${userId}/following`, {
    page,
    pageSize,
  });
}

/** 拉黑用户（自动双向解除关注）。 */
export function blockUser(userId: Id) {
  return post<BlockResultResponse>(`/api/users/${userId}/block`);
}

/** 解除拉黑。 */
export function unblockUser(userId: Id) {
  return del<BlockResultResponse>(`/api/users/${userId}/block`);
}

/** 我的屏蔽名单分页列表。 */
export function listMyBlocks(page = 1, pageSize = 10) {
  return get<PageResult<BlockedUserItem>>('/api/users/me/blocks', {
    page,
    pageSize,
  });
}
