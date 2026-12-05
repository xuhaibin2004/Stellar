/**
 * 静态资源路径解析。
 *
 * 后端返回相对路径（如 /uploads/avatars/xxx.png、/uploads/images/xxx.png）：
 * - 开发环境：直接走同源 Vite 代理（/uploads → 网关）。
 * - 生产环境：按 VITE_ASSET_BASE_URL 拼接（未配置时保持同源相对路径）。
 */
export function resolveAssetUrl(path?: string | null): string | null {
  if (!path) return null;
  // 已是绝对 URL 直接返回
  if (/^https?:\/\//i.test(path)) return path;

  const base = import.meta.env.VITE_ASSET_BASE_URL || '';
  if (!base) return path;
  return `${base.replace(/\/$/, '')}${path.startsWith('/') ? path : `/${path}`}`;
}
