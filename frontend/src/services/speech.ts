import http from './interceptor';
import type {Result} from './types';

/**
 * 语音请求的传输预算。
 *
 * <p>后端对语音模型固定给 2 分钟超时（朗读长文、识别长录音的量级），客户端必须比它更宽，
 * 否则后端还在跑、前端先报「请求超时」，用户重试就会重复计费一次。</p>
 */
const SPEECH_TIMEOUT_MS = 180_000;

/** 语音能力 API（对应后端 SpeechController）：朗读与语音转文字各用各的模型配置。 */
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
}
