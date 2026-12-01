/**
 * 工具结果的**判别层**：一份回执属于哪条展示分支。
 *
 * <p>只有回执形状多到会互串的形态才需要这一层（清单两种、记忆 wiki 四种）。
 * 判别依据是后端实测的字段名（见 `.lingxi/design/tool-result-inventory.md`），
 * 不猜"看起来像什么"——例如 {@code write_wiki} 与 {@code write_user_memory} 都有
 * {@code maxTokens}，只靠形状分不开，必须带工具名。</p>
 *
 * <p>与渲染分开的理由：判别错了会显示错东西却不报错，只有把它做成可断言的纯函数，
 * 才守得住「样本 → 分支」这条映射。</p>
 */
import {AgentToolName} from './toolNames';
import {fieldArray, fieldInt, fieldText} from './toolResultFields';

/** 清单回执的分支。 */
export type ChecklistShapeKind = 'receipt' | 'snapshot' | 'none';

/**
 * 判别清单回执：{@code checklist} 键存在即快照分支（值允许为 null），
 * {@code stepCount} 存在即写回执分支。
 */
export function resolveChecklistShape(json: Record<string, unknown> | null): ChecklistShapeKind {
  if (!json) return 'none';
  if ('checklist' in json) return 'snapshot';
  return fieldInt(json, 'stepCount') != null ? 'receipt' : 'none';
}

/** 记忆 wiki 回执的分支。 */
export type WikiShapeKind = 'write' | 'user-memory' | 'search' | 'catalog' | 'none';

/**
 * 判别记忆 wiki 回执。
 *
 * @param json     载荷里的结果对象
 * @param toolName 后端下发的工具机器名（`write_user_memory` 与写入回执只靠它区分）
 */
export function resolveWikiShape(json: Record<string, unknown> | null, toolName?: string | null): WikiShapeKind {
  if (!json) return 'none';
  // 正文分支是纯文本，压根解析不出对象；能进到这里且有 wikiName 的都算写入回执。
  if (fieldText(json, 'wikiName')) return 'write';
  if (toolName === AgentToolName.WriteUserMemory) {
    return fieldInt(json, 'maxTokens') != null ? 'user-memory' : 'none';
  }
  if (toolName === AgentToolName.SearchWiki) {
    return fieldArray(json, 'wikis').length ? 'search' : 'none';
  }
  if (toolName === AgentToolName.LoadMemory) {
    return fieldInt(json, 'total') != null ? 'catalog' : 'none';
  }
  return 'none';
}
