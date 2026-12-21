import http from './interceptor';
import type {Result} from './types';

/**
 * 语音请求的传输预算。
 *
 * <p>后端对语音模型固定给 2 分钟超时（朗读长文、识别长录音的量级），客户端必须比它更宽，
 * 否则后端还在跑、前端先报「请求超时」，用户重试就会重复计费一次。</p>
 */
const SPEECH_TIMEOUT_MS = 180_000;

/** 本地模型或运行时的安装状态。 */
export type LocalModelInstallStatus = 'NOT_INSTALLED' | 'DOWNLOADING' | 'INSTALLED' | 'FAILED';

/** 本地语音模型的能力类型。 */
export type SpeechCapability = 'ASR' | 'TTS';

/** 模型在指定语言下的质量评级。 */
export type LocalModelQuality = 'good' | 'fair' | 'poor' | 'unsupported';

/** 本地推理运行时状态视图（对应后端 LocalSpeechRuntimeVO）。 */
export interface LocalSpeechRuntimeVO {
  version?: string | null;
  platform: string;
  status: LocalModelInstallStatus;
  percent: number;
  downloadedBytes: number;
  totalBytes: number;
  diskBytes: number;
  expectedSizeBytes?: number | null;
  downloadable: boolean;
  unavailableReason?: string | null;
  error?: string | null;
}

/** 单条本地语音模型视图（覆盖识别与朗读，对应后端 LocalSpeechModelVO）。 */
export interface LocalSpeechModelVO {
  id: string;
  name: string;
  description: string;
  engineType: string;
  capability: SpeechCapability;
  sizeBytes?: number | null;
  recommendedFor: string[];
  qualityByLang: Record<string, LocalModelQuality | string>;
  status: LocalModelInstallStatus;
  percent: number;
  downloadedBytes: number;
  totalBytes: number;
  diskBytes: number;
  error?: string | null;
  downloadable: boolean;
  unavailableReason?: string | null;
}

/** 本地语音识别总览响应（对应后端 LocalSpeechOverviewVO）。 */
export interface LocalSpeechOverviewVO {
  mode: string;
  localModelId?: string | null;
  language?: string | null;
  platform: string;
  runtime: LocalSpeechRuntimeVO;
  models: LocalSpeechModelVO[];
}

/** 语音能力 API（对应后端 SpeechController 与 LocalSpeechModelController）：朗读与语音转文字各用各的模型配置。 */
export class SpeechAPI {
  /** 把正文读成内联音频。 */
  static async synthesize(text: string): Promise<Result<{base64Data: string; mimeType: string}>> {
    return http.post<any, Result<{base64Data: string; mimeType: string}>>(
      '/speech/synthesize', {text}, {timeout: SPEECH_TIMEOUT_MS});
  }

  /**
   * 把一段录音转成文本。
   *
   * <p>字段名固定为 {@code file}（后端按 `@RequestParam("file")` 取值）；
   * 带扩展名是因为部分厂商按文件名推断容器。</p>
   */
  static async transcribe(recording: Blob, extension = 'webm'): Promise<Result<string>> {
    const form = new FormData();
    form.append('file', recording, `recording.${extension}`);
    return http.post<any, Result<string>>('/speech/transcribe', form, {timeout: SPEECH_TIMEOUT_MS});
  }

  /** 读取本地语音模型清单、运行时状态及当前配置。 */
  static async localModels(): Promise<Result<LocalSpeechOverviewVO>> {
    return http.get<any, Result<LocalSpeechOverviewVO>>('/speech/local-models');
  }

  /** 启动指定本地语音模型下载。 */
  static async startLocalModelDownload(id: string): Promise<Result<LocalSpeechOverviewVO>> {
    return http.post<any, Result<LocalSpeechOverviewVO>>(
      `/speech/local-models/${encodeURIComponent(id)}/download`);
  }

  /** 取消进行中的本地语音模型下载。 */
  static async cancelLocalModelDownload(id: string): Promise<Result<LocalSpeechOverviewVO>> {
    return http.delete<any, Result<LocalSpeechOverviewVO>>(
      `/speech/local-models/${encodeURIComponent(id)}/download`);
  }

  /** 删除已安装的本地语音模型。 */
  static async deleteLocalModel(id: string): Promise<Result<LocalSpeechOverviewVO>> {
    return http.delete<any, Result<LocalSpeechOverviewVO>>(
      `/speech/local-models/${encodeURIComponent(id)}`);
  }

  /** 安装当前平台的推理运行时（独立于模型生命周期）。 */
  static async installLocalRuntime(): Promise<Result<LocalSpeechOverviewVO>> {
    return http.post<any, Result<LocalSpeechOverviewVO>>('/speech/local-runtime/download');
  }

  /** 取消进行中的推理运行时下载。 */
  static async cancelLocalRuntimeDownload(): Promise<Result<LocalSpeechOverviewVO>> {
    return http.delete<any, Result<LocalSpeechOverviewVO>>('/speech/local-runtime/download');
  }

  /** 卸载推理运行时（已装模型保留）。 */
  static async uninstallLocalRuntime(): Promise<Result<LocalSpeechOverviewVO>> {
    return http.delete<any, Result<LocalSpeechOverviewVO>>('/speech/local-runtime');
  }
}
