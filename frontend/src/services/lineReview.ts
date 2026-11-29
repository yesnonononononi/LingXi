import http from './interceptor';
import {resolveUserFacingMessage} from './interceptor';
import {isOk} from '../utils/api';
import {t} from '../i18n';
import type {Result} from './types';
import type {ChatAcceptance} from '../types/chat';
import type {LineReviewPayload, LineReviewSubmitResult} from '../types/lineReview';

/**
 * 行评论送审：同步受理、异步执行，回执只表示「已进该会话的执行队列」。
 *
 * <p>结果不在这里回推——它通过目标会话的事件流与历史接口呈现，
 * 前端切到那个会话即可看到，所以回执里没有轮次内容。</p>
 */
export async function submitLineReview(payload: LineReviewPayload): Promise<LineReviewSubmitResult> {
  const failure = t('filePreview.lineCommentSendFailed');
  try {
    const response = await http.post<any, Result<ChatAcceptance>>('/a/line-review', payload);
    return isOk(response.code) ? {ok: true, message: ''} : {ok: false, message: response.errMsg || failure};
  } catch (error) {
    return {ok: false, message: resolveUserFacingMessage(error, failure)};
  }
}
