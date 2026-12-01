/**
 * 「问 AI」的状态与调用。
 *
 * <p>模块级单例：一屏只有一个问 AI 浮层，聊天页的右键动作与浮层组件共用同一份状态，
 * 不需要 prop 透传。视觉在 {@link ../components/chat/AskAiPopover.vue}。</p>
 *
 * <p>与提示词优化同一套竞态口径：每次请求带代次，回包晚到就丢弃；关浮层即 abort，不留悬挂请求。</p>
 */
import {onScopeDispose, reactive} from 'vue';
import {AskAiAPI} from '../services/askAi';
import {isOk} from '../utils/api';
import type {ContextMenuTarget} from '../utils/contextMenu';
import {t} from '../i18n';

/** 问 AI 浮层的展示状态。 */
export interface AskAiState {
  open: boolean;
  loading: boolean;
  /** 被解释的原文（浮层标题） */
  selection: string;
  /** 模型返回的释义正文（markdown） */
  answer: string;
  /** 失败文案；空串表示没有错误 */
  error: string;
  /** 浮层锚点（视口坐标，取自右键落点） */
  x: number;
  y: number;
}

/** 调用方补给的会话级信息：选区本身由落点快照提供。 */
export interface AskAiContext {
  /** 来源会话标题，仅用于让解释贴合话题 */
  readonly sessionTitle: string;
  /** 指定模型；null 表示沿用设置里选中的模型 */
  readonly modelId?: string | number | null;
}

/** 单例状态：整屏共用一份。 */
const state = reactive<AskAiState>({
  open: false,
  loading: false,
  selection: '',
  answer: '',
  error: '',
  x: 0,
  y: 0,
});

let controller: AbortController | undefined;
/** 请求代次：回包晚到（用户已关浮层、已换选区）时丢弃结果。 */
let generation = 0;

/**
 * 用落点快照发起一次问询。
 *
 * @param target 右键那一刻冻结的落点快照
 * @param context 会话级信息
 */
const askAi = async (target: ContextMenuTarget, context: AskAiContext): Promise<void> => {
  const selection = target.selectionText.trim();
  if (!selection) {
    return;
  }
  controller?.abort();
  controller = new AbortController();
  const current = ++generation;
  state.open = true;
  state.loading = true;
  state.selection = selection;
  state.answer = '';
  state.error = '';
  state.x = target.x;
  state.y = target.y;
  try {
    const result = await AskAiAPI.ask({
      selection,
      sourceKind: target.sourceKind,
      sourceRole: target.sourceRole,
      sessionTitle: context.sessionTitle,
      nearbyText: target.nearbyText,
      modelId: context.modelId ?? null,
    }, controller.signal);
    if (current !== generation) {
      return;
    }
    if (!isOk(result.code) || typeof result.data !== 'string' || !result.data.trim()) {
      // 后端把模型侧失败翻译成中文 errMsg，原样展示比自己造一句更准
      state.error = result.errMsg?.trim() || t('chat.askAi.failed');
      return;
    }
    state.answer = result.data;
  } catch {
    if (current === generation) {
      state.error = t('chat.askAi.failed');
    }
  } finally {
    if (current === generation) {
      state.loading = false;
      controller = undefined;
    }
  }
};

/** 关闭浮层并丢弃在途请求。 */
const closeAskAi = (): void => {
  generation += 1;
  controller?.abort();
  controller = undefined;
  state.open = false;
  state.loading = false;
  state.selection = '';
  state.answer = '';
  state.error = '';
};

/**
 * 「问 AI」组合式函数。
 *
 * @returns { state, askAi, closeAskAi }
 */
export const useAskAi = () => {
  onScopeDispose(() => {
    controller?.abort();
    controller = undefined;
  });
  return {state, askAi, closeAskAi};
};
