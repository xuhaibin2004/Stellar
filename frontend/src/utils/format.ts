/**
 * 时间格式化工具。
 *
 * 后端所有 LocalDateTime 统一输出为带时区偏移的 ISO-8601 字符串
 * （Asia/Shanghai，如 2026-12-05T20:30:00+08:00），可直接交给 Date 解析。
 */

const dateTimeFormatter = new Intl.DateTimeFormat('zh-CN', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
});

const dateFormatter = new Intl.DateTimeFormat('zh-CN', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
});

/** 格式化为「2026/12/05 20:30」。 */
export function formatDateTime(iso?: string | null): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  return dateTimeFormatter.format(date);
}

/** 格式化为「2026/12/05」。 */
export function formatDate(iso?: string | null): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  return dateFormatter.format(date);
}

/** 相对时间（如「3 分钟前」）。 */
export function formatRelative(iso?: string | null): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';

  const diffMs = Date.now() - date.getTime();
  const diffSec = Math.floor(diffMs / 1000);

  if (diffSec < 60) return '刚刚';
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) return `${diffMin} 分钟前`;
  const diffHour = Math.floor(diffMin / 60);
  if (diffHour < 24) return `${diffHour} 小时前`;
  const diffDay = Math.floor(diffHour / 24);
  if (diffDay < 30) return `${diffDay} 天前`;
  return formatDate(iso);
}

/** 判断两个时间是否不同（用于展示「编辑于 ...」）。 */
export function isDifferentTime(
  a?: string | null,
  b?: string | null,
): boolean {
  if (!a || !b) return false;
  return new Date(a).getTime() !== new Date(b).getTime();
}

/** 将 datetime-local 值补全为秒精度 ISO-8601 字符串（适配 Spring LocalDateTime 解析）。 */
export function toIsoSecondPrecision(localDt: string): string | undefined {
  if (!localDt) return undefined;
  return localDt.length === 16 ? `${localDt}:00` : localDt;
}

/** 将后端 ISO-8601 时间转换为 HTML datetime-local 控件所需的本地 YYYY-MM-DDTHH:mm。 */
export function toLocalDateTimeInput(iso?: string | null): string {
  if (!iso) return '';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
