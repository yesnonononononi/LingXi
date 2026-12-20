import http from './interceptor';
import type {Result} from './types';

/** 导入结果：与后端 `ProfileImportReportVO` 同构。 */
export interface ProfileImportReport {
  formatVersion: number;
  /** 实际写入的配置文件与记录条数 */
  applied: Record<string, number>;
  /** 被清空的机器相关字段标识，如 `settings.json:storage.dataDir` */
  clearedMachineLocal: string[];
  /** 导入前现有配置的备份目录 */
  backupDir: string;
}

/** 导出/导入都是加密 + 打包，耗时与体积相关；给足预算，避免被默认 10s 打断。 */
const TRANSFER_TIMEOUT_MS = 60_000;

export class ProfileAPI {
  /** 导出加密配置包。响应是二进制流，拦截器已解包成 Blob。 */
  static export(password: string): Promise<Blob> {
    return http.post<any, Blob>('/profile/export', {password}, {
      responseType: 'blob',
      timeout: TRANSFER_TIMEOUT_MS,
    });
  }

  /** 导入配置包：整包覆盖本机同名配置，机器相关字段由后端剥离。 */
  static import(file: File, password: string): Promise<Result<ProfileImportReport>> {
    const form = new FormData();
    form.append('file', file);
    form.append('password', password);
    return http.post<any, Result<ProfileImportReport>>('/profile/import', form, {
      timeout: TRANSFER_TIMEOUT_MS,
    });
  }
}
