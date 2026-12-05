import { del, get, post, put } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  FavoriteResult,
  InteractionState,
  LikeResult,
  PostDetail,
  PostListItem,
  PostListQuery,
  PostSaveRequest,
  MyPostStatus,
  RecommendedPost,
} from '@/types/content';

/** 帖子列表（公开）。 */
export function listPosts(query: PostListQuery = {}) {
  return get<PageResult<PostListItem>>('/api/posts', query);
}

/** 我的帖子（需登录，支持状态筛选）。 */
export function listMyPosts(
  status: MyPostStatus = 'ALL',
  page = 1,
  pageSize = 10,
) {
  return get<PageResult<PostListItem>>('/api/posts/mine', {
    status,
    page,
    pageSize,
  });
}

/** 帖子详情。 */
export function getPost(id: Id) {
  return get<PostDetail>(`/api/posts/${id}`);
}

/** 相关推荐。 */
export function getRelatedPosts(id: Id, limit = 5) {
  return get<PostListItem[]>(`/api/posts/${id}/related`, { limit });
}

/** 创建帖子（publish=false 存草稿）。 */
export function createPost(payload: PostSaveRequest) {
  return post<PostDetail>('/api/posts', payload);
}

/** 更新帖子。 */
export function updatePost(id: Id, payload: PostSaveRequest) {
  return put<PostDetail>(`/api/posts/${id}`, payload);
}

/** 草稿快捷发布。 */
export function publishPost(id: Id) {
  return post<PostDetail>(`/api/posts/${id}/publish`);
}

/** 删除帖子（204）。 */
export function deletePost(id: Id) {
  return del<void>(`/api/posts/${id}`);
}

/** 互动状态（是否已赞 / 已藏 + 两个计数）。 */
export function getPostInteractions(id: Id) {
  return get<InteractionState>(`/api/posts/${id}/interactions`);
}

/** 点赞。 */
export function likePost(id: Id) {
  return post<LikeResult>(`/api/posts/${id}/like`);
}

/** 取消点赞。 */
export function unlikePost(id: Id) {
  return del<LikeResult>(`/api/posts/${id}/like`);
}

/** 收藏。 */
export function favoritePost(id: Id) {
  return post<FavoriteResult>(`/api/posts/${id}/favorite`);
}

/** 取消收藏。 */
export function unfavoritePost(id: Id) {
  return del<FavoriteResult>(`/api/posts/${id}/favorite`);
}

/** 推荐流。 */
export function listRecommendedPosts(page = 1, pageSize = 10) {
  return get<PageResult<RecommendedPost>>('/api/recommendations/posts', {
    page,
    pageSize,
  });
}
