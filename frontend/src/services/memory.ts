import http from './interceptor';
import type {Result} from './types';

/** 用户级长期记忆快照：正文是磁盘原文，token 为按后端估算口径算出的用量。 */
export interface UserMemoryVO {
  content: string;
  tokens: number;
  maxTokens: number;
}

/** 用户级记忆只读查询（对应后端 MemoryController） */
export class MemoryAPI {
  /** 当前用户级长期记忆正文与 token 用量；文件不存在时 content 为空串、tokens 为 0 */
  static async userMemory(): Promise<Result<UserMemoryVO>> {
    return http.get<any, Result<UserMemoryVO>>('/memory/user');
  }
}
