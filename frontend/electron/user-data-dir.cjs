'use strict';

const fs = require('node:fs');
const path = require('node:path');

/**
 * 用户数据目录的唯一解析入口。
 *
 * <p><b>为什么需要这一层</b>：userData 的目录名派生自产品名，而产品名从历史包名
 * {@code aether-agent-chat} 改成了 {@code LingXi}。名字一换，Electron 算出来的就是一个空目录，
 * 用户看到的是「数据全没了」。所以「新名字」和「旧数据」之间必须有一次性迁移，
 * 而迁移只能发生在 {@code app.setPath('userData', ...)} 这一刻 —— 早于任何
 * {@code app.getPath('userData')}，晚于 {@code app.setName}。</p>
 *
 * <p>迁移语义（三条，各自对应一种启动状态）：
 * <ol>
 *   <li>现行目录已存在：直接用。它要么是上次迁移的成果，要么是全新建的。</li>
 *   <li>现行目录不存在、旧目录也不存在：全新用户，用现行目录，不需要迁移。</li>
 *   <li>现行目录不存在、旧目录存在：把旧目录整体复制过来。</li>
 * </ol>
 * 复制**永不删除旧目录** —— 它是天然的回滚点，也是复制出错时唯一的退路。</p>
 *
 * <p><b>为什么先写中转目录再改名</b>：1.4 GB 级别的复制会持续若干秒，中途被杀进程
 * （关机、任务管理器、崩溃）并不罕见。直接往现行目录里写会在下次启动留下一个「看着已存在、
 * 实际缺一半」的目录，而 {@code existsSync} 只能看到它存在 —— 于是永远不再迁移，用户拿到半个档案。
 * 先写 {@code <现行目录>.migrating}、复制完整再一次性 {@code renameSync}，
 * 中断留下的中转目录下次启动会被清掉重来，现行目录要么完整、要么不存在，没有第三种状态。</p>
 */

/** 现行目录名：与 {@code package.json} 的 {@code name} 一致。 */
const CURRENT_DIR_NAME = 'LingXi';

/** 历史包名派生的目录名：已发布版本的数据就躺在这里，只读、只复制、不删除。 */
const LEGACY_DIR_NAME = 'aether-agent-chat';

/** 开发态单独一份：与安装版共用会互相覆盖单实例锁和 API 地址。 */
const DEVELOPMENT_SUFFIX = '-development';

/** 复制中的中转后缀：改名成功前它不算「现行目录已存在」。 */
const PENDING_SUFFIX = '.migrating';

/**
 * 解析并（必要时）迁移用户数据目录。
 *
 * @param {object} options 解析参数
 * @param {string} options.appDataDir Electron 的 {@code appData} 根目录（Windows 上是 {@code %APPDATA%}）
 * @param {boolean} options.isPackaged 是否安装版；开发态与安装版各用一份目录
 * @returns {string} 可交给 {@code app.setPath('userData', ...)} 的绝对路径
 */
function resolveUserDataDir({ appDataDir, isPackaged }) {
  const suffix = isPackaged ? '' : DEVELOPMENT_SUFFIX;
  const current = path.join(appDataDir, CURRENT_DIR_NAME + suffix);
  const legacy = path.join(appDataDir, LEGACY_DIR_NAME + suffix);

  if (fs.existsSync(current)) return current;
  if (!fs.existsSync(legacy)) return current;

  return migrateLegacyProfile(legacy, current) ? current : legacy;
}

/**
 * 把旧目录整体复制成现行目录。
 *
 * <p>失败时回落到旧目录继续用：数据一点没动，本次启动照常可用，下次启动再试一次。
 * 这比「迁移失败就报错退出」友好得多 —— 复制失败通常是磁盘满或杀软锁文件，
 * 把用户拦在门外解决不了其中任何一个。</p>
 *
 * <p><b>回落还有个附带好处</b>：单实例锁挂在 userData 上。升级时若旧版本仍在运行，
 * 复制必然因文件占用失败，此时回落旧目录正好与旧进程抢到同一把锁 —— 新进程退出，
 * 而不是两个进程各用一份目录各起一个后端、互相踩数据。</p>
 *
 * @param {string} legacy 旧目录（已确认存在）
 * @param {string} current 目标目录（已确认不存在）
 * @returns {boolean} 迁移是否成功
 */
function migrateLegacyProfile(legacy, current) {
  const pending = current + PENDING_SUFFIX;
  try {
    // 上一轮被杀留下的半成品：先清掉，避免把过期文件混进这次的结果。
    fs.rmSync(pending, { recursive: true, force: true });
    fs.cpSync(legacy, pending, { recursive: true, force: true, preserveTimestamps: true });
    fs.renameSync(pending, current);
    console.log(`[user-data] 已从旧目录迁移用户数据: ${legacy} -> ${current}`);
    return true;
  } catch (error) {
    console.warn(`[user-data] 迁移失败，本次沿用旧目录 ${legacy}: ${(error && error.message) || error}`);
    try {
      fs.rmSync(pending, { recursive: true, force: true });
    } catch (cleanupError) {
      // 清不掉也不影响本次启动（用的还是旧目录），下次启动会再清一次
    }
    return false;
  }
}

module.exports = { resolveUserDataDir };
