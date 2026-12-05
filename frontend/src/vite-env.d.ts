/// <reference types="vite/client" />

/**
 * Vite 环境变量类型声明。
 */
interface ImportMetaEnv {
  /** 生产环境静态资源基础 URL（未配置时使用同源相对路径） */
  readonly VITE_ASSET_BASE_URL?: string;
  /** 开发环境代理目标（仅 vite.config.ts 读取） */
  readonly VITE_PROXY_TARGET?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
