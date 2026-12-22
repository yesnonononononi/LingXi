import http from './interceptor';
import type {Result} from './types';
import type {SkillVO, SkillDetailVO} from '../types/chat';

/** 本地 Skill API (对应后端 SkillController) */
export class SkillAPI {
  /** 获取本地 Skill 清单 (GET /skill/list)；能力未开启时 data 为空数组 */
  static async list(): Promise<Result<SkillVO[]>> {
    return http.get<any, Result<SkillVO[]>>('/skill/list');
  }

  /** 获取单个 Skill 的详情与正文 (GET /skill/detail?name=...) */
  static async detail(name: string): Promise<Result<SkillDetailVO>> {
    return http.get<any, Result<SkillDetailVO>>('/skill/detail', {params: {name}});
  }
}
