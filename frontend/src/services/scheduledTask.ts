import http from './interceptor';
import type {Result} from './types';
import type {SessionVO} from '../types/chat';
import type {ScheduledTaskCommand, ScheduledTaskVO} from '../types/scheduledTask';
import {getApiBaseUrl} from '../utils/apiConfig';

export class ScheduledTaskAPI {
  static async list(): Promise<Result<ScheduledTaskVO[]>> {
    return http.get<any, Result<ScheduledTaskVO[]>>('/scheduled-tasks');
  }

  static async detail(id: string): Promise<Result<ScheduledTaskVO>> {
    return http.get<any, Result<ScheduledTaskVO>>(`/scheduled-tasks/${encodeURIComponent(id)}`);
  }

  static async create(command: ScheduledTaskCommand): Promise<Result<ScheduledTaskVO>> {
    return http.post<any, Result<ScheduledTaskVO>>('/scheduled-tasks', command);
  }

  static async update(id: string, command: ScheduledTaskCommand): Promise<Result<ScheduledTaskVO>> {
    return http.put<any, Result<ScheduledTaskVO>>(`/scheduled-tasks/${encodeURIComponent(id)}`, command);
  }

  static async pause(id: string): Promise<Result<ScheduledTaskVO>> {
    return http.post<any, Result<ScheduledTaskVO>>(`/scheduled-tasks/${encodeURIComponent(id)}/pause`);
  }

  static async resume(id: string, runImmediately = false): Promise<Result<ScheduledTaskVO>> {
    return http.post<any, Result<ScheduledTaskVO>>(
      `/scheduled-tasks/${encodeURIComponent(id)}/resume?runImmediately=${runImmediately}`,
    );
  }

  static async delete(id: string): Promise<Result<void>> {
    return http.delete<any, Result<void>>(`/scheduled-tasks/${encodeURIComponent(id)}`);
  }

  static async sessions(id: string): Promise<Result<SessionVO[]>> {
    return http.get<any, Result<SessionVO[]>>(`/scheduled-tasks/${encodeURIComponent(id)}/sessions`);
  }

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

  static attachmentUrl(id: string, attachmentId: string): string {
    return `${getApiBaseUrl()}/scheduled-tasks/${encodeURIComponent(id)}/attachments/${encodeURIComponent(attachmentId)}`;
  }
}
