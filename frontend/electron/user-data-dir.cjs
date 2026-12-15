'use strict';

const fs = require('node:fs');
const path = require('node:path');

/**
 * 用户数据目录的唯一解析入口。
 *
 * <p>userData 的目录名派生自产品名，而产品名从历史包名 {@code aether-agent-chat} 改成了
 * {@code LingXi}。名字一换，Electron 算出来的就是空目录，用户看到的是「数据全没了」，
 * 所以首次启动要把旧目录改名接管过来 —— 改名只能发生在 {@code app.setPath('userData', ...)}
 * 这一刻：早于任何 {@code app.getPath('userData')}，晚于 {@code app.setName}。</p>
 *
 * <p><b>接管用改名，不用复制</b>：同一个 AppData 根下的改名是原子的、瞬时完成的，不存在
 * 「复制到一半被杀」的中间态，也不需要中转目录；接管成功后旧目录名一并消失，不会留下两份
 * 档案谁说了算的歧义。复制那 1.6 GB 里绝大多数还是 Chromium 缓存。</p>
 *
 * <p><b>改名失败就沿用旧目录</b>：唯一现实的失败成因是旧目录里有文件正被占用 —— 也就是已有实例
 * 在用这份档案（Windows 拒绝对含打开句柄的目录改名）。回落旧目录后本次启动照常可用，而单实例锁
 * 挂在旧目录上，正好把这个新进程挡在门外，不会出现两个进程各用一份目录。</p>
 */

/** 现行目录名：与 {@code package.json} 的 {@code name} 一致。 */
const CURRENT_DIR_NAME = 'LingXi';

/** 历史包名派生的目录名：只作为改名接管的来源，接管之后这个名字就不再存在。 */
const LEGACY_DIR_NAME = 'aether-agent-chat';

/** 开发态单独一份：与安装版共用会互相覆盖单实例锁和 API 地址。 */
const DEVELOPMENT_SUFFIX = '-development';

/**
 * 解析用户数据目录，并把历史包名的目录接管到现行名字下。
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

  if (fs.existsSync(current)) {
    discardLegacy(legacy);
    return current;
  }
  if (!fs.existsSync(legacy)) return current;

  return adoptLegacy(legacy, current);
}

/**
 * 把旧目录改名为现行目录。
 *
 * @param {string} legacy 旧目录（已确认存在）
 * @param {string} current 目标目录（已确认不存在）
 * @returns {string} 本次启动实际使用的目录
 */
function adoptLegacy(legacy, current) {
  try {
    fs.renameSync(legacy, current);
    console.log(`[user-data] 用户数据目录已改名为现行目录: ${legacy} -> ${current}`);
    return current;
  } catch (error) {
    console.warn(`[user-data] 改名失败，本次沿用旧目录 ${legacy}: ${(error && error.message) || error}`);
    return legacy;
  }
}

/**
 * 现行目录已就位时，并存的旧目录只是早先复制迁移留下的废弃副本：删掉它，旧名字才彻底消失。
 *
 * <p>异步删除：几万个文件同步删会把启动卡住几秒，而这份清理不影响任何正确性 ——
 * 删不掉（被占用）就下次启动再删。</p>
 *
 * @param {string} legacy 旧目录路径
 */
function discardLegacy(legacy) {
  if (!fs.existsSync(legacy)) return;
  fs.rm(legacy, { recursive: true, force: true }, (error) => {
    if (error) console.warn(`[user-data] 清理废弃旧目录失败，下次启动再试: ${legacy}: ${error.message}`);
  });
}

module.exports = { resolveUserDataDir };
