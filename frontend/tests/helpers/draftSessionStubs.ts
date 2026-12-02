import {ref} from 'vue';
import type {DraftSessionResult} from '../../src/composables/useDraftSession';

/**
 * 测试用的草稿会话桩。
 *
 * <p>建会话与切工作空间都走真实后端接口，单测里不该真的发请求：这里统一给一个
 * 「不可用」的结果，让被测模块的其余逻辑照常跑。</p>
 *
 * <p>同时带上 {@code initialListsSettled}：「初始化列表（会话/工作区/模型）是否已落地」
 * 是 {@code ChatWorkspaceOptions} 的必填项，{@code loadInitialData} 会往它写值。
 * 漏给时挂载期会抛「Cannot set properties of undefined」，表象与初始化逻辑无关。</p>
 */
export function draftSessionStubs() {
  const failure = async (): Promise<DraftSessionResult> => ({ok: false, sessionId: '', message: '草稿会话桩'});
  return {
    ensureDraftSession: failure,
    switchWorkspaceTo: failure,
    syncWorkspaceId: () => {},
    creating: ref(false),
    initialListsSettled: ref(false),
  };
}
