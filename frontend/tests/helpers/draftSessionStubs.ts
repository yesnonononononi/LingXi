import {ref} from 'vue';
import type {DraftSessionResult} from '../../src/composables/useDraftSession';

/**
 * 测试用的草稿会话桩。
 *
 * <p>建会话与切工作空间都走真实后端接口，单测里不该真的发请求：这里统一给一个
 * 「不可用」的结果，让被测模块的其余逻辑照常跑。</p>
 */
export function draftSessionStubs() {
  const failure = async (): Promise<DraftSessionResult> => ({ok: false, sessionId: '', message: '草稿会话桩'});
  return {
    ensureDraftSession: failure,
    switchWorkspaceTo: failure,
    syncWorkspaceId: () => {},
    creating: ref(false),
  };
}
