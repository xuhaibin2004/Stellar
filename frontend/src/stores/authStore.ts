import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import type { LoginUser } from '@/types/auth';

const STORAGE_KEY = 'new-stellar-auth';

interface AuthState {
  accessToken: string | null;
  refreshToken: string | null;
  user: LoginUser | null;
  /** 是否已完成本地持久化水合 */
  hydrated: boolean;
  setSession: (payload: {
    accessToken: string;
    refreshToken: string;
    user: LoginUser;
  }) => void;
  setAccessToken: (token: string) => void;
  setUser: (user: LoginUser) => void;
  clear: () => void;
  setHydrated: (value: boolean) => void;
}

/**
 * 登录态存储。
 *
 * 注意：refreshToken 为单次消费轮换制，必须与 accessToken 原子更新，
 * 任何刷新失败都要整体清空，避免残留的旧 refreshToken 被再次提交（会触发后端令牌重放检测并吊销整条会话族）。
 */
export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      accessToken: null,
      refreshToken: null,
      user: null,
      hydrated: false,
      setSession: ({ accessToken, refreshToken, user }) =>
        set({ accessToken, refreshToken, user }),
      setAccessToken: (accessToken) => set({ accessToken }),
      setUser: (user) => set({ user }),
      clear: () => set({ accessToken: null, refreshToken: null, user: null }),
      setHydrated: (hydrated) => set({ hydrated }),
    }),
    {
      name: STORAGE_KEY,
      partialize: (state) => ({
        accessToken: state.accessToken,
        refreshToken: state.refreshToken,
        user: state.user,
      }),
      onRehydrateStorage: () => (state) => {
        state?.setHydrated(true);
      },
    },
  ),
);

/** 非组件环境（HTTP 拦截器）读取登录态。 */
export const authStoreApi = {
  getState: () => useAuthStore.getState(),
  subscribe: useAuthStore.subscribe,
};
