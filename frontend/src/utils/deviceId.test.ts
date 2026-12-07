import { beforeEach, describe, expect, it } from 'vitest';
import {
  __resetMemoryDeviceId,
  DEVICE_ID_STORAGE_KEY,
  getOrCreateDeviceId,
} from './deviceId';

describe('utils/deviceId', () => {
  beforeEach(() => {
    window.localStorage.clear();
    __resetMemoryDeviceId();
  });

  it('首次调用生成并持久化 stellar_device_id，后续调用返回同一值', () => {
    expect(window.localStorage.getItem(DEVICE_ID_STORAGE_KEY)).toBeNull();

    const first = getOrCreateDeviceId();
    expect(first).toBeTruthy();
    expect(first.length).toBeLessThanOrEqual(64);
    expect(window.localStorage.getItem(DEVICE_ID_STORAGE_KEY)).toBe(first);

    // 清除进程内存缓存后仍可从 localStorage 读回相同值
    __resetMemoryDeviceId();
    const second = getOrCreateDeviceId();
    expect(second).toBe(first);
  });
});
