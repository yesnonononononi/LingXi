import {computed, onBeforeUnmount, ref} from 'vue';
import {SpeechAPI} from '../services/speech';
import {classifyResult, resolveUserFacingMessage, toApiError} from '../services/interceptor';
import {t} from '../i18n';

/**
 * 朗读一条回复（后端语音合成 → 本地播放）。
 *
 * <p>三个约束决定了这里的形状：</p>
 * <ul>
 *   <li><b>同一时刻只念一条</b>：状态与音频元素都放在模块级，两段声音叠着放没有任何使用场景；</li>
 *   <li><b>再点一次就是停止</b>：按钮只有一个，播放中没有第二个停止入口；</li>
 *   <li><b>失败必须说出口</b>：模型没选、模型报错、浏览器拒放，都走 {@link SpeechSources.onError}；
 *       其中「模型没选」由后端给中文业务文案（它是配置的唯一判据），前端不另存一份判断。</li>
 * </ul>
 */

export interface SpeechSources {
  /** 本条消息的唯一标识：同一时刻只朗读一条，靠它判断「现在放的是不是我」。 */
  id: () => string;
  /** 待朗读的正文（只读正文，不读选中文本）。 */
  text: () => string;
  /** 失败与前置未配置的唯一告知出口。 */
  onError: (message: string) => void;
}

/** 正在请求/播放的那条消息；空串表示空闲。 */
const activeId = ref('');
/** 已发出请求、音频还没拿到。 */
const loading = ref(false);

let audio: HTMLAudioElement | null = null;

const stop = (): void => {
  audio?.pause();
  audio = null;
  loading.value = false;
  activeId.value = '';
};

export function useSpeechPlayback(sources: SpeechSources) {
  const state = computed<'idle' | 'loading' | 'playing'>(() => {
    if (activeId.value !== sources.id()) return 'idle';
    return loading.value ? 'loading' : 'playing';
  });

  const fail = (error: unknown): void => {
    stop();
    sources.onError(resolveUserFacingMessage(error, t('chat.message.speakFailed')));
  };

  const toggle = async (): Promise<void> => {
    const id = sources.id();
    if (activeId.value === id) {
      stop();
      return;
    }
    stop();
    const text = sources.text().trim();
    if (!text) return;
    activeId.value = id;
    loading.value = true;
    try {
      const result = await SpeechAPI.synthesize(text);
      // 等待期间用户可能已经停止或改念另一条：此时这次结果不再有人要。
      if (activeId.value !== id) return;
      const failure = classifyResult(result);
      if (failure) {
        fail(failure);
        return;
      }
      const base64 = result.data?.base64Data ?? '';
      if (!base64) {
        fail(new Error('speech response carries no audio'));
        return;
      }
      const element = new Audio(`data:${result.data?.mimeType || 'audio/mpeg'};base64,${base64}`);
      audio = element;
      loading.value = false;
      element.onended = () => { if (audio === element) stop(); };
      element.onerror = () => { if (audio === element) fail(new Error('audio element failed')); };
      await element.play();
    } catch (error) {
      if (activeId.value !== id) return;
      console.error('朗读失败:', error);
      fail(toApiError(error));
    }
  };

  onBeforeUnmount(() => {
    if (activeId.value === sources.id()) stop();
  });

  return {state, toggle};
}
