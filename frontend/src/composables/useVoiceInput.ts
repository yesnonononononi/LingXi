import {onBeforeUnmount, ref} from 'vue';
import {SpeechAPI} from '../services/speech';
import {classifyResult, resolveUserFacingMessage, toApiError} from '../services/interceptor';
import {useUserConfigStore} from '../stores/userConfigStore';
import {encodeBlobToWav16kMono} from '../utils/audioWav';
import {t} from '../i18n';

/**
 * 语音输入（录音 → 后端语音转文字 → 文本）。
 *
 * <p>录音用 MediaRecorder，识别走后端语音输入模型：宿主 Chromium 的 SpeechRecognition
 * 在桌面 WebView 里没有内置引擎，接口在、识别恒失败，所以这里不再依赖它。</p>
 *
 * <p>本 composable 只管「录」和「转」，不碰输入框：文本从 {@link VoiceInputSources.onText}
 * 交出去，插到哪里、光标怎么放由调用方决定。语音输入模型有没有配好由后端说（它是唯一判据）。</p>
 */

export interface VoiceInputSources {
  /** 识别出文本后的出口。 */
  onText: (text: string) => void;
  /** 权限被拒、环境不支持、识别失败与没有内容的唯一告知出口。 */
  onNotice: (message: string) => void;
}

/** 容器优先级：Chromium 产 opus/webm，其他宿主退到 ogg。 */
const MIME_CANDIDATES = ['audio/webm;codecs=opus', 'audio/webm', 'audio/ogg;codecs=opus', 'audio/ogg'];

const pickMimeType = (): string => {
  if (typeof MediaRecorder === 'undefined') return '';
  return MIME_CANDIDATES.find(type => MediaRecorder.isTypeSupported(type)) ?? '';
};

const extensionOf = (mimeType: string): string => {
  if (mimeType.includes('wav')) return 'wav';
  if (mimeType.includes('ogg')) return 'ogg';
  return 'webm';
};

/** 麦克风被拒与「环境不支持」要分开说：前者用户能在系统设置里改，后者不能。 */
const isPermissionDenied = (error: unknown): boolean => error instanceof DOMException
  && (error.name === 'NotAllowedError' || error.name === 'SecurityError');

export function useVoiceInput(sources: VoiceInputSources) {
  const recording = ref(false);
  const transcribing = ref(false);

  let recorder: MediaRecorder | null = null;
  let stream: MediaStream | null = null;
  let chunks: Blob[] = [];

  const releaseStream = (): void => {
    stream?.getTracks().forEach(track => track.stop());
    stream = null;
  };

  const transcribe = async (blob: Blob, mimeType: string): Promise<void> => {
    transcribing.value = true;
    try {
      const store = useUserConfigStore();
      let payload = blob;
      let uploadMime = mimeType;
      if (store.transcriptionMode === 'LOCAL') {
        try {
          payload = await encodeBlobToWav16kMono(blob);
          uploadMime = 'audio/wav';
        } catch (encodeError) {
          console.error('录音转码 WAV 失败:', encodeError);
          sources.onNotice(t('chat.input.voiceEncodeFailed'));
          return;
        }
      }
      const result = await SpeechAPI.transcribe(payload, extensionOf(uploadMime));
      const failure = classifyResult(result);
      if (failure) {
        sources.onNotice(resolveUserFacingMessage(failure, t('chat.input.voiceFailed')));
        return;
      }
      const text = (result.data ?? '').trim();
      if (!text) {
        sources.onNotice(t('chat.input.voiceEmpty'));
        return;
      }
      sources.onText(text);
    } catch (error) {
      console.error('语音转文字失败:', error);
      sources.onNotice(resolveUserFacingMessage(toApiError(error), t('chat.input.voiceFailed')));
    } finally {
      transcribing.value = false;
    }
  };

  const start = async (): Promise<void> => {
    if (recording.value || transcribing.value) return;
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      sources.onNotice(t('chat.input.voiceUnavailable'));
      return;
    }
    try {
      stream = await navigator.mediaDevices.getUserMedia({audio: true});
    } catch (error) {
      sources.onNotice(isPermissionDenied(error)
        ? t('chat.input.voicePermissionDenied')
        : t('chat.input.voiceUnavailable'));
      return;
    }
    const mimeType = pickMimeType();
    const active = new MediaRecorder(stream, mimeType ? {mimeType} : undefined);
    recorder = active;
    chunks = [];
    active.ondataavailable = event => {
      if (event.data.size > 0) chunks.push(event.data);
    };
    active.onstop = () => {
      releaseStream();
      recorder = null;
      const recorded = new Blob(chunks, {type: mimeType || 'audio/webm'});
      chunks = [];
      if (recorded.size === 0) {
        sources.onNotice(t('chat.input.voiceEmpty'));
        return;
      }
      void transcribe(recorded, mimeType);
    };
    active.start();
    recording.value = true;
  };

  /** 停止只负责收尾：识别在 {@code onstop} 里发起，避免丢最后一段数据。 */
  const stop = (): void => {
    if (!recorder || recorder.state === 'inactive') return;
    recording.value = false;
    recorder.stop();
  };

  const toggle = (): void => {
    if (recording.value) stop();
    else void start();
  };

  onBeforeUnmount(() => {
    if (recorder && recorder.state !== 'inactive') recorder.stop();
    recording.value = false;
    releaseStream();
  });

  return {recording, transcribing, toggle};
}
