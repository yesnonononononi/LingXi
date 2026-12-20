/**
 * CLI 语义版本：`lx --version` 与 ACP `initialize` 的 agentInfo.version 共用这一个来源。
 *
 * <p>值必须与 `package.json` 的 `version` 一致（单测里对着锁），
 * 构建时由 esbuild 内联，运行时不读文件。</p>
 */
export const LX_VERSION = '0.1.0';
