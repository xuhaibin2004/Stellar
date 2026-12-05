import { get } from './client';
import type { Board, Tag, TagFollowResult } from '@/types/content';
import { del, put } from './client';
import type { Id } from '@/types/api';

/** 板块列表。 */
export function listBoards() {
  return get<Board[]>('/api/boards');
}

/** 板块详情（按 slug）。 */
export function getBoardBySlug(slug: string) {
  return get<Board>(`/api/boards/${slug}`);
}

/** 标签列表（发现与搜索）。 */
export function listTags(limit = 50, keyword?: string) {
  return get<Tag[]>('/api/tags', { limit, keyword });
}

/** 我关注的标签（需登录）。 */
export function listFollowingTags() {
  return get<Tag[]>('/api/tags/following');
}

/** 标签详情。 */
export function getTag(id: Id) {
  return get<Tag>(`/api/tags/${id}`);
}

/** 关注标签。 */
export function followTag(id: Id) {
  return put<TagFollowResult>(`/api/tags/${id}/follow`);
}

/** 取消关注标签。 */
export function unfollowTag(id: Id) {
  return del<TagFollowResult>(`/api/tags/${id}/follow`);
}
