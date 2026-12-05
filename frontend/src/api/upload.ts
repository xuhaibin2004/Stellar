import { post } from './client';
import type { UploadImageResult } from '@/types/content';

/** 图片上传允许的 MIME。 */
export const ALLOWED_IMAGE_TYPES = [
  'image/png',
  'image/jpeg',
  'image/gif',
  'image/webp',
] as const;

/** 内容图片大小上限：5MB。 */
export const MAX_IMAGE_SIZE = 5 * 1024 * 1024;

/** 头像大小上限：2MB。 */
export const MAX_AVATAR_SIZE = 2 * 1024 * 1024;

/** 预检图片文件；不合法时抛出可读错误。 */
export function validateImageFile(file: File, maxSize = MAX_IMAGE_SIZE): void {
  if (!(ALLOWED_IMAGE_TYPES as readonly string[]).includes(file.type)) {
    throw new Error('仅支持 PNG / JPEG / GIF / WebP 格式的图片');
  }
  if (file.size > maxSize) {
    const mb = Math.round(maxSize / 1024 / 1024);
    throw new Error(`图片大小不能超过 ${mb}MB`);
  }
}

/** 上传内容图片（multipart/form-data，字段名 file）。 */
export function uploadImage(file: File) {
  validateImageFile(file, MAX_IMAGE_SIZE);
  const form = new FormData();
  form.append('file', file);
  return post<UploadImageResult>('/api/uploads/images', form);
}
