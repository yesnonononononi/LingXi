/**
 * 工具配置分组：判别码由后端下发（`ToolCategory#code`），前端只负责分组、排序与取中文/英文组名。
 *
 * <p>分组只影响「配工具」界面的展示；勾选与保存仍按工具机器名，本文件不参与任何持久化。</p>
 */
import type {ToolVO} from '../types/chat';
import {t} from '../i18n';

/**
 * 已知判别码。后端新增类别时这里不必立刻改：未知码统一并入 `other`，
 * 工具不会消失，只是排到最后。
 */
export const TOOL_CATEGORY_CODE = {
  FileSystem: 'file-system',
  Image: 'image',
  Command: 'command',
  MemoryWiki: 'memory-wiki',
  Checklist: 'checklist',
  Plan: 'plan',
  Collaboration: 'collaboration',
  Mcp: 'mcp',
  Skill: 'skill',
  Schedule: 'schedule',
  Context: 'context',
  Other: 'other',
} as const;

/** 组序：与后端枚举声明顺序一致，`other` 兜底永远排最后。 */
const TOOL_CATEGORY_ORDER: readonly string[] = Object.values(TOOL_CATEGORY_CODE);

/** 判别码 → 组名文案 key。 */
const TOOL_CATEGORY_LABEL_KEY: Readonly<Record<string, string>> = {
  [TOOL_CATEGORY_CODE.FileSystem]: 'toolCategory.fileSystem',
  [TOOL_CATEGORY_CODE.Image]: 'toolCategory.image',
  [TOOL_CATEGORY_CODE.Command]: 'toolCategory.command',
  [TOOL_CATEGORY_CODE.MemoryWiki]: 'toolCategory.memoryWiki',
  [TOOL_CATEGORY_CODE.Checklist]: 'toolCategory.checklist',
  [TOOL_CATEGORY_CODE.Plan]: 'toolCategory.plan',
  [TOOL_CATEGORY_CODE.Collaboration]: 'toolCategory.collaboration',
  [TOOL_CATEGORY_CODE.Mcp]: 'toolCategory.mcp',
  [TOOL_CATEGORY_CODE.Skill]: 'toolCategory.skill',
  [TOOL_CATEGORY_CODE.Schedule]: 'toolCategory.schedule',
  [TOOL_CATEGORY_CODE.Context]: 'toolCategory.context',
  [TOOL_CATEGORY_CODE.Other]: 'toolCategory.other',
};

/** 一个分组：`code` 是判别码（供测试与去重），`label` 是当前语言的组名。 */
export interface ToolGroup {
  code: string;
  label: string;
  tools: ToolVO[];
}

/** 归组：未知判别码并入 `other`，空组不产出，组内保持后端下发的顺序。 */
export function resolveToolGroups(tools: readonly ToolVO[]): ToolGroup[] {
  const buckets = new Map<string, ToolVO[]>();
  for (const tool of tools) {
    const raw = tool.category ?? '';
    const code = TOOL_CATEGORY_ORDER.includes(raw) ? raw : TOOL_CATEGORY_CODE.Other;
    const bucket = buckets.get(code);
    if (bucket) bucket.push(tool);
    else buckets.set(code, [tool]);
  }
  return TOOL_CATEGORY_ORDER
    .filter(code => buckets.has(code))
    .map(code => ({
      code,
      label: t(TOOL_CATEGORY_LABEL_KEY[code] ?? 'toolCategory.other'),
      tools: buckets.get(code) as ToolVO[],
    }));
}

/** 组内是否已全选。 */
export function isGroupFullySelected(group: ToolGroup, selected: readonly string[]): boolean {
  return group.tools.length > 0 && group.tools.every(tool => selected.includes(tool.name));
}

/** 组级勾选：已全选则整组取消，否则补齐本组缺失项；其它组的勾选原样保留。 */
export function toggleGroupSelection(group: ToolGroup, selected: readonly string[]): string[] {
  const names = group.tools.map(tool => tool.name);
  if (isGroupFullySelected(group, selected)) {
    return selected.filter(name => !names.includes(name));
  }
  const merged = [...selected];
  for (const name of names) {
    if (!merged.includes(name)) merged.push(name);
  }
  return merged;
}
