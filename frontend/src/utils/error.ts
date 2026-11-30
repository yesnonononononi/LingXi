/**
 * 统一错误信息解析工具
 *
 * 契约来源：
 *   - REST：com.summit.ddd.application.vo.Result 的错误文案恒在 `errMsg`。
 *   - SSE ：com.summit.core.conversation.event.ExecutionErrorEvent 的文案在 `errMsg`（补充在 `extraDes`）。
 *   - 前端本地：JS 原生 Error 使用 `message`（axios/fetch 抛出的对象亦然）。
  * 因此只认这两个字段，其余历史别名（error/err/msg）后端从不产生，已移除。
 */

import {t} from '../i18n';

const ERROR_FIELD_KEYS = ['errMsg', 'message'] as const;
const MAX_UNWRAP_DEPTH = 5;
/** 兜底错误文案（随语言切换，故在调用时取值）。 */
const fallbackMessage = (): string => t('error.fallbackExecution');

/** 按别名清单取出第一个非空错误字段 */
function pickErrorField(source: Record<string, any>): unknown {
  for (const key of ERROR_FIELD_KEYS) {
    const value = source[key];
    if (value === null || value === undefined || value === '') continue;
    return value;
  }
  return undefined;
}

export function extractErrorMessage(rawError: any): string {
  if (rawError === null || rawError === undefined) {
    return fallbackMessage();
  }

  // 对象形态：继续向下找第一个错误字段
  if (typeof rawError === 'object') {
    const nested = pickErrorField(rawError as Record<string, any>);
    if (nested !== undefined) {
      return extractErrorMessage(nested);
    }
    try {
      return JSON.stringify(rawError);
    } catch {
      return String(rawError);
    }
  }

    let text = String(rawError).trim();
  if (!text) return fallbackMessage();

  for (let depth = 0; depth < MAX_UNWRAP_DEPTH; depth++) {
    const trimmed = text.trim();
    const isJsonLike =
      (trimmed.startsWith('{') && trimmed.endsWith('}')) ||
      (trimmed.startsWith('[') && trimmed.endsWith(']'));
    if (!isJsonLike) break;

    let parsed: any;
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      break;
    }

    if (typeof parsed === 'string') {
      text = parsed;
      continue;
    }

    if (parsed && typeof parsed === 'object') {
      const nested = pickErrorField(parsed);
      if (nested !== undefined) {
        text = String(nested);
        continue;
      }
    }
    break;
  }

    return text.trim() || fallbackMessage();
}

