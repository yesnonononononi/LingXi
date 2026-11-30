import http from './interceptor';
import type {Result} from './types';
import type {InstructionVO} from '../types/chat';

/**
 * 指令预测 API（对应后端 InstructionController）。
 *
 * <p>生成/查询只有一个入口：这一轮有旧预测就返回旧的，没有才生成。**没有「生成」与「查询」两个接口**，
 * 也没有失效/刷新入口 —— 每轮一条是后端保证的语义，前端不需要也不应该自己维护缓存。</p>
 */
export class InstructionAPI {
  static async next(sessionId: string | number, turnId: string | number): Promise<Result<InstructionVO | null>> {
    // 雪花 ID 一律按字符串下发：走 JSON 数字会被 JS 抹掉精度。
    const query = `?sessionId=${encodeURIComponent(String(sessionId))}&turnId=${encodeURIComponent(String(turnId))}`;
    return http.get<any, Result<InstructionVO | null>>(`/instruction/next${query}`);
  }

  /**
   * 上报「用户采纳了这轮建议」：预测质量的正样本。
   *
   * <p>纯遥测，不参与任何业务判断 —— 调用方不等待、不处理失败，用户已经在输入框里打字了，
   * 这里再弹错误提示只会干扰他。</p>
   */
  static async accept(sessionId: string | number, turnId: string | number): Promise<void> {
    const query = `?sessionId=${encodeURIComponent(String(sessionId))}&turnId=${encodeURIComponent(String(turnId))}`;
    await http.post<any, Result<void>>(`/instruction/accept${query}`);
  }
}
