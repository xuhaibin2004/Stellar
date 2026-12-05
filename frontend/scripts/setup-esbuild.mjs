#!/usr/bin/env node
/**
 * 一次性环境自检 + esbuild 二进制重定位脚本。
 *
 * 背景：本机环境对「路径中含空格的可执行文件」存在拦截（esbuild.exe 返回退出码 5 / ACCESS_DENIED）。
 * 项目路径 `D:\项目\Project\New Stellar` 含空格，导致 esbuild 的 postinstall 与后续调用全部失败。
 *
 * 解决方案：把 esbuild.exe 复制到纯 ASCII 路径，并通过 ESBUILD_BINARY_PATH 指向它。
 * 该环境变量会被 esbuild 的 JS API 优先读取，从而绕过路径限制。
 *
 * 用法：node scripts/setup-esbuild.mjs
 * 产物：.env.local 中写入 ESBUILD_BINARY_PATH（Vite / Vitest 会自动加载）
 */
import { execFileSync } from 'node:child_process';
import { copyFileSync, existsSync, mkdirSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const projectRoot = path.resolve(import.meta.dirname, '..');
const nodeModules = path.join(projectRoot, 'node_modules');

/** 收集 node_modules 下所有 esbuild.exe（主依赖 + vite-node / vitest 的嵌套副本）。 */
function findEsbuildBinaries() {
  const candidates = [
    path.join(nodeModules, '@esbuild', 'win32-x64', 'esbuild.exe'),
    path.join(nodeModules, 'vite-node', 'node_modules', '@esbuild', 'win32-x64', 'esbuild.exe'),
    path.join(nodeModules, 'vitest', 'node_modules', '@esbuild', 'win32-x64', 'esbuild.exe'),
  ];
  return candidates.filter((p) => existsSync(p));
}

/** 判断某个可执行文件在当前环境能否正常运行。 */
function canRun(exePath) {
  try {
    const out = execFileSync(exePath, ['--version'], { encoding: 'utf8' });
    return { ok: true, version: out.trim() };
  } catch {
    return { ok: false, version: null };
  }
}

function main() {
  const binaries = findEsbuildBinaries();
  if (binaries.length === 0) {
    console.error('[setup-esbuild] 未找到 esbuild.exe，请先执行 npm install --ignore-scripts');
    process.exit(1);
  }

  const primary = binaries[0];
  const probe = canRun(primary);

  if (probe.ok) {
    console.log(`[setup-esbuild] esbuild 可直接运行（${probe.version}），无需重定位。`);
    return;
  }

  console.log(
    '[setup-esbuild] 检测到 esbuild.exe 无法在项目路径下执行（通常是路径含空格被环境拦截）。',
  );

  // 重定位到纯 ASCII 路径
  const binDir = path.join(os.homedir(), 'WorkBuddy', 'esbuild-bin');
  mkdirSync(binDir, { recursive: true });
  const relocated = path.join(binDir, 'esbuild.exe');
  copyFileSync(primary, relocated);

  const verify = canRun(relocated);
  if (!verify.ok) {
    console.error('[setup-esbuild] 重定位后仍无法执行，请检查系统安全策略。');
    process.exit(1);
  }

  // 写入 .env.local（Vite 会自动加载，vitest 同样读取）
  const envPath = path.join(projectRoot, '.env.local');
  const content = [
    '# 由 scripts/setup-esbuild.mjs 自动生成，请勿手改',
    '# 原因：项目路径含空格时 esbuild.exe 被环境拦截（退出码 5）',
    `ESBUILD_BINARY_PATH=${relocated.replace(/\\/g, '/')}`,
    '',
  ].join('\n');
  writeFileSync(envPath, content, 'utf8');

  console.log(`[setup-esbuild] 已重定位至 ${relocated}（版本 ${verify.version}）`);
  console.log(`[setup-esbuild] 已写入 ${envPath}`);
  console.log(
    '[setup-esbuild] 注意：Vite 加载配置文件时不会读取 .env.local，' +
      '请通过 npm 脚本运行（脚本已注入该环境变量）。',
  );
}

main();
