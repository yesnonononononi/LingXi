/**
 * 轮次改动清单接口：按轮次读取本轮净改动。
 *
 * <p><b>为什么面板要单独取数</b>：运行中的轮次视图不带改动清单
 * （文件重放不进「每个工具块收尾」的热路径），对话末尾的卡片又只在终态轮次才有数据。
 * 这个端点按需汇总，执行途中与收尾之后都能读到同一口径的清单。</p>
 *
 * <p>{@code turnId} 一律按字符串透传：雪花 ID 超出 {@code Number.MAX_SAFE_INTEGER}，
 * 走 {@code Number()} 会静默改掉末位，查到别的轮次上。</p>
 */
import http from './interceptor';
import type {Result} from './types';
import type {TurnFileChangeVO} from '../types/block';

export class TurnFileChangeAPI {
  /** 按轮次汇总本轮净改动；运行中的轮次同样可读。 */
  static async summary(turnId: string): Promise<Result<TurnFileChangeVO[]>> {
    return http.get<unknown, Result<TurnFileChangeVO[]>>(
      `/a/file-edits/turns/${encodeURIComponent(turnId)}/summary`);
  }
}
