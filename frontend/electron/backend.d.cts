/**
 * `electron/backend.cjs` 的类型声明。
 *
 * <p>供 vite.config.ts 读取开发端口常量时做类型检查；对外形态与约束见
 * `electron/backend.cjs` 的文件注释。</p>
 */

/** 安装版端口。 */
export const BACKEND_PORT: number;
/** 开发版端口：Vite 代理目标与凭证 origin 共用的真源。 */
export const DEV_BACKEND_PORT: number;
/** 当前档位的默认后端 origin。 */
export function backendOrigin(isPackaged: boolean): string;
