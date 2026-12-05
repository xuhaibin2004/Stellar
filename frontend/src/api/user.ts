import { get, post, put } from './client';
import type { Id, PageResult } from '@/types/api';
import type { PostListItem } from '@/types/content';
import type {
  AvatarUploadResult,
  CurrentUser,
  UpdateProfileRequest,
  UserProfile,
} from '@/types/user';

/** 当前登录用户。 */
export function getMe() {
  return get<CurrentUser>('/api/users/me');
}

/** 更新资料。 */
export function updateMe(payload: UpdateProfileRequest) {
  return put<CurrentUser>('/api/users/me', payload);
}

/** 上传头像（multipart/form-data，字段名 file，≤2MB）。 */
export function uploadAvatar(file: File) {
  const form = new FormData();
  form.append('file', file);
  return post<AvatarUploadResult>('/api/users/me/avatar', form);
}

/** 公开个人主页。 */
export function getUserProfile(id: Id) {
  return get<UserProfile>(`/api/users/${id}`);
}

/** 我的收藏（帖子列表）。 */
export function listMyFavorites(page = 1, pageSize = 10) {
  return get<PageResult<PostListItem>>('/api/users/me/favorites', {
    page,
    pageSize,
  });
}
