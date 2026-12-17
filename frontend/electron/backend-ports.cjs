'use strict';

/**
 * 后端端口常量：vite 配置与 Electron 主进程共用的唯一真源。
 *
 * <p><b>本文件不得 require 任何 node 内置模块</b>：vite.config.ts 会被 Vite 打包成 ESM 再加载，
 * 被打进配置的 CJS 里的 require('child_process') 会变成运行时不支持的动态 require，
 * 开发服务器直接起不来（Dynamic require of "child_process" is not supported）。
 * 启动后端用的内置模块留在 backend.cjs，这里只放数值。</p>
 */

/** 安装版端口。 */
const BACKEND_PORT = 8088;
/** 开发版端口：Vite 代理目标与凭证 origin 共用的真源。 */
const DEV_BACKEND_PORT = 8089;

module.exports = {BACKEND_PORT, DEV_BACKEND_PORT};
