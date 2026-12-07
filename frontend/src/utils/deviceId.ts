export const DEVICE_ID_STORAGE_KEY = 'stellar_device_id';

let memoryDeviceId: string | null = null;

/** 生成随机 32 字符 hex（crypto.randomUUID 不可用时的兜底）。 */
function fallbackDeviceId(): string {
  const bytes = new Uint8Array(16);
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < bytes.length; i += 1) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

function generateDeviceId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return fallbackDeviceId();
}

/**
 * 读取或创建持久化浏览器设备标识，供后端 X-Device-Id 识别当前登录设备。
 * 在隐私模式禁用 localStorage 时降级为进程内记忆值，不抛异常。
 */
export function getOrCreateDeviceId(): string {
  try {
    const existing = window.localStorage.getItem(DEVICE_ID_STORAGE_KEY);
    if (existing && existing.trim()) {
      const normalized = existing.trim().slice(0, 64);
      memoryDeviceId = normalized;
      return normalized;
    }
  } catch {
    // 忽略存储读取异常，走内存兜底
  }

  if (memoryDeviceId) return memoryDeviceId;

  const next = generateDeviceId().slice(0, 64);
  memoryDeviceId = next;
  try {
    window.localStorage.setItem(DEVICE_ID_STORAGE_KEY, next);
  } catch {
    // 忽略存储写入异常
  }
  return next;
}

/** 仅供测试清理内存缓存。 */
export function __resetMemoryDeviceId(): void {
  memoryDeviceId = null;
}
