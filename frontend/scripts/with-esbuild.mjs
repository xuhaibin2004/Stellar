#!/usr/bin/env node
/**
 * 命令包装器：自动注入 ESBUILD_BINARY_PATH 后再执行目标命令。
 *
 * 原因：本机环境拦截「路径含空格的可执行文件」，项目路径 `D:\项目\Project\New Stellar`
 * 含空格，导致 node_modules 下的 esbuild.exe 返回退出码 5。
 * scripts/setup-esbuild.mjs 已把 esbuild 复制到纯 ASCII 路径并写入 .env.local，
 * 但 Vite 在加载 vite.config.ts 时还不会读取 .env.local，因此需要这里提前注入。
 *
 * 用法：node scripts/with-esbuild.mjs <command> [args...]
 * 例如：node scripts/with-esbuild.mjs vitest run
 */
import { spawn } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';

const projectRoot = path.resolve(import.meta.dirname, '..');
const envPath = path.join(projectRoot, '.env.local');

/** 从 .env.local 读取 ESBUILD_BINARY_PATH（若存在）。 */
function readEsbuildPath() {
  if (process.env.ESBUILD_BINARY_PATH) return process.env.ESBUILD_BINARY_PATH;
  if (!existsSync(envPath)) return undefined;

  const content = readFileSync(envPath, 'utf8');
  for (const line of content.split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const index = trimmed.indexOf('=');
    if (index < 0) continue;
    const key = trimmed.slice(0, index).trim();
    if (key !== 'ESBUILD_BINARY_PATH') continue;
    const value = trimmed.slice(index + 1).trim();
    return value || undefined;
  }
  return undefined;
}

const [command, ...args] = process.argv.slice(2);

if (!command) {
  console.error('[with-esbuild] 用法：node scripts/with-esbuild.mjs <command> [args...]');
  process.exit(1);
}

const esbuildPath = readEsbuildPath();
if (esbuildPath && !existsSync(esbuildPath)) {
  console.warn(
    `[with-esbuild] ESBUILD_BINARY_PATH 指向的文件不存在：${esbuildPath}\n` +
      '请先执行：node scripts/setup-esbuild.mjs',
  );
}

const binDir = path.join(projectRoot, 'node_modules', '.bin');
const pathSep = process.platform === 'win32' ? ';' : ':';

const child = spawn(command, args, {
  stdio: 'inherit',
  shell: process.platform === 'win32',
  cwd: projectRoot,
  env: {
    ...process.env,
    ...(esbuildPath ? { ESBUILD_BINARY_PATH: esbuildPath } : {}),
    // 让本地安装的 CLI 优先被解析到
    PATH: `${binDir}${pathSep}${process.env.PATH ?? ''}`,
  },
});

child.on('error', (error) => {
  console.error(`[with-esbuild] 无法启动 ${command}：`, error.message);
  process.exit(1);
});

child.on('exit', (code, signal) => {
  if (signal) {
    process.kill(process.pid, signal);
    return;
  }
  process.exit(code ?? 0);
});
