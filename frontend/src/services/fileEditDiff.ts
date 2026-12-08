/**
 * 单条编辑记录自身那一次改动的差异。
 *
 * <p>为什么必须现取：`write_file` 的 `OVERRIDE` / `PREPEND` / `APPEND` 只下发新内容，
 * 旧内容从来不在工具入参里 —— 本地渲染只能画出「整份文件全绿」，与卡片头部由后端算出的
 * `+N −M` 自相矛盾。差异本身后端在登记时就算好了（`file_record.diff`），这里只是取回来。</p>
 *
 * <p>与预览面板的「本次改动」区分：那边要的是「到这条记录为止累积改成了什么」，
 * 走 `/a/file-edits/{executionId}/{recordId}`；工具卡片正文要的是「这一次调用改了什么」，
 * 走 `/a/file-edits/patch/...`。同一个文件改两次时两者必然不同。</p>
 */
import http from './interceptor';
import type {Result} from './types';

/** 与后端 `FileEditDiff` 同形。 */
export interface FileEditDiff {
  filePath: string;
  /** 基线到该记录的 unified diff；超限时被截断并置 `truncated`。 */
  unifiedDiff: string;
  truncated: boolean;
  executionId: string;
  recordId: string;
}

export class FileEditDiffAPI {

  /** 读一条记录自身那次改动的差异。 */
  static async patch(executionId: string, recordId: string): Promise<Result<FileEditDiff>> {
    return http.get<any, Result<FileEditDiff>>(
      `/a/file-edits/patch/${encodeURIComponent(executionId)}/${encodeURIComponent(recordId)}`);
  }
}
