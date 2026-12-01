/**
 * 「问 AI」的状态、调用与上下文来源。
 *
 * <p>模块级单例：一屏只有一个问 AI 浮层，任何入口（聊天正文、文件预览行菜单、以后的输入框）
 * 都打同一份状态。视觉在 {@link ../components/chat/AskAiPopover.vue}，浮层挂在 `App.vue`。</p>
 *
 * <p>上下文分两层：选区与来源来自落点快照 {@link ContextMenuTarget}；会话标题由**当前页面**通过
 * {@link configureAskAiContext} 提供 —— 探测层不知道路由，页面也不知道菜单怎么探。
 * 页面没提供时标题留空，照样能问。</p>
 *
 * <p>竞态口径与提示词优化一致：每次请求带代次，回包晚到就丢弃；关闭即 abort，不留悬挂请求。</p>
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
  /** 浮层锚点（视口坐标，取自触发落点） */
  x: number;
  y: number;
}

/** 调用方补给的场景信息。 */
export interface AskAiContext {
  /** 来源场景标题（会话名），仅用于让解释贴合语境 */
  readonly sessionTitle: string;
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
 * 当前页面的上下文提供者。
 *
 * <p>谁置位：页面挂载时调用 {@link configureAskAiContext}；谁清除：该页卸载时调用返回的撤销函数。
 * 清不掉会怎样：页面没了却还留着旧会话名 —— 所以撤销函数要放进 `onBeforeUnmount`。</p>
 */
let contextProvider: (() => Partial<AskAiContext>) | null = null;

/**
 * 登记当前页面的问 AI 上下文，返回撤销函数。
 *
 * @param provider 返回会话标题
 * @returns 撤销登记的函数（页面卸载时调用，且只撤销自己那一份）
 */
export const configureAskAiContext = (provider: () => Partial<AskAiContext>): (() => void) => {
  contextProvider = provider;
  return () => {
    if (contextProvider === provider) {
      contextProvider = null;
    }
  };
};

/**
 * 合成最终上下文：显式入参优先，其次页面提供者，最后回落空标题。
 *
 * <p>模型不在这里选：问 AI 走「其它模型配置」里的旁路模型（后端 `BypassSettings`），
 * 与聊天窗口当前模型无关 —— 旁路语义就是「一次性的后台小任务」。</p>
 *
 * @param override 调用点显式给出的字段
 * @returns 完整的上下文
 */
const resolveContext = (override?: Partial<AskAiContext>): AskAiContext => {
  const provided = contextProvider?.() ?? {};
  return {
    sessionTitle: override?.sessionTitle ?? provided.sessionTitle ?? '',
  };
};

/**
 * 用落点快照发起一次问询。
 *
 * @param target 触发那一刻冻结的落点快照
 * @param override 本入口想覆盖的上下文字段（一般不需要传）
 */
export const askAi = async (target: ContextMenuTarget, override?: Partial<AskAiContext>): Promise<void> => {
  const selection = target.selectionText.trim();
  if (!selection) {
    return;
  }
  const context = resolveContext(override);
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
      fileName: target.fileName ?? null,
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
export const closeAskAi = (): void => {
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
