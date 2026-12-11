import {onBeforeUnmount, ref} from 'vue';
import {t, useI18n} from '../i18n';

/**
 * 语音听写（Web Speech API）。
 *
 * <p>能力来源是宿主 Chromium 的 SpeechRecognition。两个事实决定了这里的形状：</p>
 * <ul>
 *   <li><b>接口存在 ≠ 引擎可用</b>：识别引擎要等 {@code start()} 之后才会用错误码回报不可用
 *       （Electron 内置构建缺远程服务与本地语言包，恒定失败），没有任何同步探测手段；</li>
 *   <li><b>失败必须说出口</b>：静默复位会让用户以为是自己的问题，所以失败统一走
 *       {@link DictationSources.onUnavailable}。</li>
 * </ul>
 *
 * <p>本 composable 只管「听」，不碰输入框：识别结果从 {@link DictationSources.onText} 交出去，
 * 插到哪里、是否移动光标由调用方决定。</p>
 */

/** 单条识别结果：候选列表，取首选。 */
interface DictationResult {
  readonly length: number;
  [index: number]: {readonly transcript: string} | undefined;
}

interface DictationResultEvent {
  readonly results: {readonly length: number; [index: number]: DictationResult | undefined};
}

interface DictationErrorEvent {
  readonly error: string;
}

/** 宿主 SpeechRecognition 的最小投影（TS 的 DOM 类型库不含这些定义）。 */
interface DictationRecognition {
  lang: string;
  continuous: boolean;
  interimResults: boolean;
  onresult: ((event: DictationResultEvent) => void) | null;
  onerror: ((event: DictationErrorEvent) => void) | null;
  onend: (() => void) | null;
  start: () => void;
  stop: () => void;
  abort: () => void;
}

type DictationCtor = new () => DictationRecognition;

export interface DictationSources {
  /** 识别出文本后的出口。 */
  onText: (text: string) => void;
  /** 识别不可用或失败时的唯一告知出口，调用方负责让用户看见。 */
  onUnavailable: (message: string) => void;
}

/**
 * 取宿主的 SpeechRecognition 构造器。
 *
 * @returns 没有该接口时为 null；非 null 只代表接口存在，不代表引擎可用。
 */
const resolveCtor = (): DictationCtor | null => {
  if (typeof window === 'undefined') return null;
  const host = window as unknown as {
    SpeechRecognition?: DictationCtor;
    webkitSpeechRecognition?: DictationCtor;
  };
  return host.SpeechRecognition ?? host.webkitSpeechRecognition ?? null;
};

/**
 * 拼接整段识别结果。
 *
 * <p>{@code results} 是「结果列表 × 候选列表」，逐条取首选候选：只读第一项会丢掉分段结果。</p>
 */
const transcriptOf = (event: DictationResultEvent): string => {
  const parts: string[] = [];
  for (let index = 0; index < event.results.length; index += 1) {
    const transcript = event.results[index]?.[0]?.transcript;
    if (transcript) parts.push(transcript);
  }
  return parts.join('').trim();
};

/**
 * 错误码 → 用户能据此行动的结论。
 *
 * @returns null 表示这次不算法故障：{@code aborted} 是用户自己按的停止，{@code no-speech} 是没说话。
 */
const failureMessageOf = (error: string): string | null => {
  if (error === 'aborted' || error === 'no-speech') return null;
  if (error === 'not-allowed') return t('chat.input.voicePermissionDenied');
  return t('chat.input.voiceUnavailable');
};

/**
 * 语音听写状态机。
 *
 * @param sources 结果与失败的两个出口。
 * @returns {@code listening} 是否正在听，{@code toggle} 开始 / 停止的唯一入口。
 */
export function useDictation(sources: DictationSources) {
  const {locale} = useI18n();
  const listening = ref(false);
  /** 当前这次识别会话；null 表示没在听，旧实例的回调据此失效。 */
  let session: DictationRecognition | null = null;

  const reset = (): void => {
    session = null;
    listening.value = false;
  };

  const start = (): void => {
    const Ctor = resolveCtor();
    if (!Ctor) {
      sources.onUnavailable(t('chat.input.voiceUnavailable'));
      return;
    }
    const recognition = new Ctor();
    session = recognition;
    listening.value = true;
    // 识别语种跟随界面语言：两边不一致时念出来的字必然是错的
    recognition.lang = locale.value;
    recognition.continuous = false;
    recognition.interimResults = false;
    recognition.onresult = event => {
      if (session !== recognition) return;
      const text = transcriptOf(event);
      if (text) sources.onText(text);
    };
    recognition.onerror = event => {
      if (session !== recognition) return;
      reset();
      const message = failureMessageOf(event.error);
      if (message) sources.onUnavailable(message);
    };
    recognition.onend = () => {
      if (session === recognition) reset();
    };
    recognition.start();
  };

  /** 停止：用 {@code stop} 而非 {@code abort}，让引擎结算已听到的内容；收尾统一由 onend 做。 */
  const stop = (): void => {
    if (!session) return;
    listening.value = false;
    session.stop();
  };

  const toggle = (): void => {
    if (listening.value) stop();
    else start();
  };

  onBeforeUnmount(() => {
    session?.abort();
    reset();
  });

  return {listening, toggle};
}
