/**
 * 「问 AI」的状态、调用与上下文来源。
 *
 * <p>模块级单例：一屏只有一个问 AI 浮层，任何入口（聊天正文、文件预览行菜单、以后的输入框）
 * 都打同一份状态。视觉在 {@link ../components/chat/AskAiPopover.vue}，浮层挂在 `App.vue`。</p>
 *
 * <p>上下文分两层：选区与来源来自落点快照 {@link ContextMenuTarget}，续聊时每轮都要重发（后端据此
 * 重新下发被解释的原文）——所以首轮拿到的那份快照要留到浮层关闭；会话标题由**当前页面**通过
 * {@link configureAskAiContext} 提供。页面没提供时标题留空，照样能问。</p>
 *
 * <p>连续对话的上下文在后端内存里，由 {@code conversationId} 指认；后端认不出这个标识（进程重启、
 * 被淘汰、已清除）时会另起一段并回新的标识，这里据标识变化重置展示，避免把模型看不见的历史留在屏幕上。</p>
 *
 * <p>竞态口径与提示词优化一致：每次请求带代次，回包晚到就丢弃；关闭即 abort，不留悬挂请求。</p>
 */
import {onScopeDispose, reactive} from 'vue';
import type {AskAiAnswer} from '../services/askAi';
import {AskAiAPI} from '../services/askAi';
import {isOk} from '../utils/api';
import type {ContextMenuTarget} from '../utils/contextMenu';
import {t, useI18n} from '../i18n';

/** 一轮对话：首轮没有追问文本，是右键直接问「解释这段文本」。 */
export interface AskAiTurn {
  question: string;
  answer: string;
}

/** 问 AI 浮层的展示状态。 */
export interface AskAiState {
  open: boolean;
  loading: boolean;
  /** 被解释的原文（浮层标题） */
  selection: string;
  /** 已完成的轮次，按时间顺序 */
  turns: AskAiTurn[];
  /** 失败文案；空串表示没有错误 */
  error: string;
  /** 浮层锚点（视口坐标，取自触发落点） */
  x: number;
  y: number;
  /** 当前对话标识；空表示还没有可续聊的对话 */
  conversationId: string | null;
}

/** 调用方补给的场景信息。 */
export interface AskAiContext {
  /** 来源场景标题（会话名），仅用于让解释贴合语境 */
  readonly sessionTitle: string;
  /** 来源会话标识（可选）；供后端渲染旁路模型动态请求头 */
  readonly sessionId?: string | null;
}

/** 界面语言：释义输出语言由它决定，不跟原文走。 */
const {locale: uiLocale} = useI18n();

/** 单例状态：整屏共用一份。 */
const state = reactive<AskAiState>({
  open: false,
  loading: false,
  selection: '',
  turns: [],
  error: '',
  x: 0,
  y: 0,
  conversationId: null,
});

let controller: AbortController | undefined;
/** 请求代次：回包晚到（用户已关浮层、已换选区）时丢弃结果。 */
let generation = 0;
/** 这段对话的落点快照：续聊时原文与来源仍要重发，只有首轮拿到过。 */
let origin: ContextMenuTarget | undefined;
let overrideContext: Partial<AskAiContext> | undefined;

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
 * @returns 完整的上下文
 */
const resolveContext = (): AskAiContext => {
  const provided = contextProvider?.() ?? {};
  return {
    sessionTitle: overrideContext?.sessionTitle ?? provided.sessionTitle ?? '',
    sessionId: overrideContext?.sessionId ?? provided.sessionId ?? null,
  };
};

/**
 * 用落点快照发起一次问询（新开一段对话）。
 *
 * @param target 触发那一刻冻结的落点快照
 * @param override 本入口想覆盖的上下文字段（一般不需要传）
 */
export const askAi = async (target: ContextMenuTarget, override?: Partial<AskAiContext>): Promise<void> => {
  const selection = target.selectionText.trim();
  if (!selection) {
    return;
  }
  origin = target;
  overrideContext = override;
  controller?.abort();
  controller = new AbortController();
  const current = ++generation;
  state.open = true;
  state.loading = true;
  state.selection = selection;
  state.turns = [];
  state.error = '';
  state.conversationId = null;
  state.x = target.x;
  state.y = target.y;
  await send({question: ''}, current, controller.signal);
};

/**
 * 在当前对话里追问一句。
 *
 * @param question 用户输入的追问
 */
export const askFollowUp = async (question: string): Promise<void> => {
  const text = question.trim();
  if (!text || !origin || state.loading) {
    return;
  }
  controller?.abort();
  controller = new AbortController();
  const current = ++generation;
  state.loading = true;
  state.error = '';
  await send({question: text, conversationId: state.conversationId ?? undefined}, current, controller.signal);
};

/**
 * 清除当前对话：展示立刻清空，后端上下文异步清掉。
 */
export const clearAskAiConversation = (): void => {
  const conversationId = state.conversationId;
  state.conversationId = null;
  state.turns = [];
  state.error = '';
  if (conversationId) {
    void AskAiAPI.clear(conversationId).catch(() => undefined);
  }
};

/**
 * 发一轮问询并把结果落到展示上。
 *
 * @param turn 本轮追问（首轮为空串）与续聊标识
 * @param current 本次请求的代次
 * @param signal 中止信号
 */
const send = async (
  turn: {question: string; conversationId?: string},
  current: number,
  signal: AbortSignal
): Promise<void> => {
  const target = origin;
  if (!target) {
    return;
  }
  const context = resolveContext();
  try {
    const result = await AskAiAPI.ask({
      selection: state.selection,
      sourceKind: target.sourceKind,
      sourceRole: target.sourceRole,
      sessionTitle: context.sessionTitle,
      nearbyText: target.nearbyText,
      fileName: target.fileName ?? null,
      conversationId: turn.conversationId ?? null,
      question: turn.question || null,
      sessionId: context.sessionId ?? null,
      locale: uiLocale.value,
    }, signal);
    if (current !== generation) {
      return;
    }
    const answer = result.data?.answer?.trim() ?? "";
    if (!isOk(result.code) || !result.data || !answer) {
      // 后端把模型侧失败翻译成中文 errMsg，原样展示比自己造一句更准
      state.error = result.errMsg?.trim() || t('chat.askAi.failed');
      return;
    }
    commit(turn.question, result.data, answer);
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

/**
 * 把一轮回答落到展示上：后端换了对话标识说明上下文已经没了，历史要跟着重置。
 *
 * @param question 本轮追问（首轮为空串）
 * @param data 后端返回的对话标识与回答
 * @param answer 已 trim 的回答正文
 */
const commit = (question: string, data: AskAiAnswer, answer: string): void => {
  if (state.conversationId && data.conversationId !== state.conversationId) {
    state.turns = [{question: '', answer}];
  } else {
    state.turns.push({question, answer});
  }
  state.conversationId = data.conversationId;
};

/** 关闭浮层并丢弃在途请求。 */
export const closeAskAi = (): void => {
  generation += 1;
  controller?.abort();
  controller = undefined;
  origin = undefined;
  overrideContext = undefined;
  state.open = false;
  state.loading = false;
  state.selection = '';
  state.turns = [];
  state.error = '';
  state.conversationId = null;
};

/**
 * 「问 AI」组合式函数。
 *
 * @returns { state, askAi, askFollowUp, clearConversation, closeAskAi }
 */
export const useAskAi = () => {
  onScopeDispose(() => {
    controller?.abort();
    controller = undefined;
  });
  return {state, askAi, askFollowUp, clearConversation: clearAskAiConversation, closeAskAi};
};
