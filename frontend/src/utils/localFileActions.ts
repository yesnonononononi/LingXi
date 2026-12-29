/**
 * 「本地文件」三条动作的唯一入口：定位到文件管理器、复制绝对路径、复制文件名。
 *
 * <p>同一组动作同时出现在右键菜单（本地文件链接 / 附件卡片）与 HTML 预览头部菜单里，
 * 文案键与执行体收在这里一份，调用方只决定「执行完怎么反馈」——右键菜单静默，头部菜单弹 toast。</p>
 */
import {extractLocalFileName} from './localFileLink';
import {revealFileInFolder} from './platform';

/** 动作 id，与右键菜单的 {@code LocalFileMenuCommand} 同名，两边共用一份文案。 */
export type LocalFileActionId = 'revealLocalFile' | 'copyLocalFilePath' | 'copyLocalFileName';

/**
 * 动作的 i18n 文案键（contextMenu 分组）。
 *
 * <p>同类动作在两套菜单里必须是同一个叫法，不各开一份译文。</p>
 */
export const LOCAL_FILE_ACTION_LABEL_KEY: Record<LocalFileActionId, string> = {
  revealLocalFile: 'contextMenu.revealLocalFile',
  copyLocalFilePath: 'contextMenu.copyLocalFilePath',
  copyLocalFileName: 'contextMenu.copyLocalFileName',
};

/**
 * 执行一个本地文件动作。
 *
 * @param id 动作 id
 * @param path 本机绝对路径
 * @returns 真的落地为 true：复制类指写进剪贴板，定位类指文件管理器打开了；失败原因已打日志
 */
export async function runLocalFileAction(id: LocalFileActionId, path: string): Promise<boolean> {
  if (id === 'revealLocalFile') {
    return revealFileInFolder(path);
  }
  const text = id === 'copyLocalFilePath' ? path : extractLocalFileName(path);
  if (!text) {
    return false;
  }
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch (err) {
    console.error('复制到剪贴板失败:', err);
    return false;
  }
}
