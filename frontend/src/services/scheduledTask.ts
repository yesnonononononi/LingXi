import http from './interceptor';
import type { Result } from './types';
import type { SessionVO } from '../types/chat';
import type { ScheduledTaskCommand, ScheduledTaskVO } from '../types/scheduledTask';
import { getApiBaseUrl } from '../utils/apiConfig';

/**
 * 定时任务的 HTTP 入口。
 *
 * 每个可变操作都返回**整条任务快照**（而不是只回 200）：一次改动的副作用可能落在
 * 状态、计数、下次触发时间多处，让前端拿快照回填比让它自己推断可靠。
 */
export class ScheduledTaskAPI {
  static async list(): Promise<Result<ScheduledTaskVO[]>> {
    return http.get<any, Result<ScheduledTaskVO[]>>('/scheduled-tasks');
  }

  static async create(command: ScheduledTaskCommand): Promise<Result<ScheduledTaskVO>> {
    return http.post<any, Result<ScheduledTaskVO>>('/scheduled-tasks', command);
  }

  static async update(id: string, command: ScheduledTaskCommand): Promise<Result<ScheduledTaskVO>> {
    return http.put<any, Result<ScheduledTaskVO>>(`/scheduled-tasks/${encodeURIComponent(id)}`, command);
  }

  /** 暂停：只停「下一次触发」，正在跑的那一轮会跑完。 */
  static async pause(id: string): Promise<Result<ScheduledTaskVO>> {
    return http.post<any, Result<ScheduledTaskVO>>(`/scheduled-tasks/${encodeURIComponent(id)}/pause`);
  }

  /** 恢复；`runImmediately` 为真时同时把下次触发时间提前到现在（「立即执行」走的就是它）。 */
  static async resume(id: string, runImmediately = false): Promise<Result<ScheduledTaskVO>> {
    return http.post<any, Result<ScheduledTaskVO>>(
      `/scheduled-tasks/${encodeURIComponent(id)}/resume?runImmediately=${runImmediately}`,
    );
  }

  static async delete(id: string): Promise<Result<void>> {
    return http.delete<any, Result<void>>(`/scheduled-tasks/${encodeURIComponent(id)}`);
  }

  /** 该任务产生的审计会话；删除任务不会波及它们。 */
  static async sessions(id: string): Promise<Result<SessionVO[]>> {
    return http.get<any, Result<SessionVO[]>>(`/scheduled-tasks/${encodeURIComponent(id)}/sessions`);
  }

  /** 上传附件：每次一张，返回带最新附件列表的任务快照。 */
  static async uploadAttachment(id: string, file: File): Promise<Result<ScheduledTaskVO>> {
    const formData = new FormData();
    formData.append('image', file);
    return http.post<any, Result<ScheduledTaskVO>>(
      `/scheduled-tasks/${encodeURIComponent(id)}/attachments`,
      formData,
      { headers: { 'Content-Type': 'multipart/form-data' } },
    );
  }

  static async deleteAttachment(id: string, attachmentId: string): Promise<Result<ScheduledTaskVO>> {
    return http.delete<any, Result<ScheduledTaskVO>>(
      `/scheduled-tasks/${encodeURIComponent(id)}/attachments/${encodeURIComponent(attachmentId)}`,
    );
  }

  /** 附件直链：交给 `<img src>` 拉取，因此返回的是完整 URL，不是响应体。 */
  static attachmentUrl(id: string, attachmentId: string): string {
    return `${getApiBaseUrl()}/scheduled-tasks/${encodeURIComponent(id)}/attachments/${encodeURIComponent(attachmentId)}`;
  }
}
