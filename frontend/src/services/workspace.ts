import http from './interceptor';
import type {Result} from './types';
import type {PageResult, WorkspaceBrowseVO, WorkspaceRequest, WorkspaceVO} from '../types/chat';

/** 4. 工作空间 API (对应后端 WorkspaceController) */
export class WorkspaceAPI {
  static async list(page = 1, pageSize = 50): Promise<Result<PageResult<WorkspaceVO>>> {
    return http.get<any, Result<PageResult<WorkspaceVO>>>(`/workspace/list?page=${page}&pageSize=${pageSize}`);
  }

  static async findById(id: number | string): Promise<Result<WorkspaceVO>> {
    return http.get<any, Result<WorkspaceVO>>(`/workspace/find/${id}`);
  }

  static async add(data: WorkspaceRequest): Promise<Result<number>> {
    return http.post<any, Result<number>>('/workspace/add', data);
  }

  /**
   * 浏览后端机器上的目录（工作区选择器）。
   *
   * <p>不传 path 时只回起点（文件系统根 + 后端主目录）。目录属于后端那台机器，
   * 客户端选不了也验不了，只能问它。</p>
   */
  static async browse(path?: string | null, offset?: number): Promise<Result<WorkspaceBrowseVO>> {
    const params = new URLSearchParams();
    if (path) params.set('path', path);
    if (offset) params.set('offset', String(offset));
    const query = params.toString();
    return http.get<any, Result<WorkspaceBrowseVO>>(`/workspace/browse${query ? `?${query}` : ''}`);
  }

  static async del(id: number | string): Promise<Result<void>> {
    return http.delete<any, Result<void>>(`/workspace/del?id=${id}`);
  }
}
