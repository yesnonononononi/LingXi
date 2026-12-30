/**
 * 宿主样式锚点契约。
 *
 * <p>插件改宿主外观只有一条合法路径：`[data-slot]`（严格模式不接受别的写法）。锚点被删或改名，
 * 插件样式不会报错，只会静默失效 —— 界面上看是「插件突然不生效了」，查起来毫无线索。
 * 所以这里把承诺给插件的锚点逐个钉住，并顺带证明它们确实能通过 `scoped: true` 的严格校验。</p>
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {addPluginStyle} from '../src/plugins/pluginStyles';

const read = (rel: string): string => readFileSync(resolve(process.cwd(), rel), 'utf8');

/** 文件 → 该文件必须提供的锚点；含 `${` 的是模板里动态拼出来的名字。 */
const ANCHOR_AREAS: ReadonlyArray<readonly [string, readonly string[]]> = [
  ['src/views/settings/SettingsModal.vue', [
    'settings-modal-shell',
    'settings-modal-header',
    'settings-nav',
    'settings-content',
    'settings-tab-${activeTab}',
  ]],
  ['src/components/chat/ChatMessageItem.vue', [
    'message-actions-bar',
    'message-item',
    'user-message-bubble',
    'assistant-body',
    'process-panel',
  ]],
  ['src/components/chat/ChatProcessSegment.vue', ['process-segment']],
  // 侧栏与输入区是插件改外观最常用的两块（含 `sidebar.footer` 槽位所在的底部固定条）。
  ['src/components/chat/Sidebar.vue', [
    'sidebar',
    'sidebar-new-session',
    'sidebar-scheduled-tasks',
    'sidebar-filter-input',
    'sidebar-footer-bar',
  ]],
  ['src/components/chat/SidebarWorkspaceTree.vue', [
    'workspace-tree',
    'workspace-row',
    'workspace-group',
    'session-rows',
    'batch-operation',
    'batch-operation-bar',
    'batch-operation-exit',
    'tree-menu',
  ]],
  ['src/components/chat/SidebarSessionRow.vue', ['session-row', 'session-row-actions']],
  ['src/components/chat/ChatInputArea.vue', [
    'chat-input-shell',
    'chat-input-card',
    'chat-input-command-menu',
    'chat-input-agent-menu',
  ]],
  ['src/components/chat/ChatInputPlusMenu.vue', ['chat-input-plus-menu', 'chat-input-plus-submenu']],
  ['src/components/chat/ChatInputEffortControl.vue', ['chat-input-effort-trigger', 'chat-input-effort-menu']],
  ['src/components/chat/ChatInputAccessMenu.vue', ['chat-input-access-menu']],
  ['src/components/chat/ChatInputBranchMenu.vue', ['chat-input-branch-menu']],
  ['src/components/chat/ChatInputFileMentionMenu.vue', ['chat-input-file-mention-menu']],
  ['src/components/chat/ChatInputContextUsage.vue', ['context-usage', 'chat-input-usage-tip']],
  ['src/components/chat/ChatInputModelSelector.vue', ['model-selector']],
  ['src/components/chat/ChatInputSendButton.vue', ['send-button']],
  ['src/components/chat/MessageActionsBar.vue', [
    'message-action-copy',
    'message-action-status',
    'message-action-usage',
    'message-action-duration',
    'message-action-time',
  ]],
  ['src/components/chat/TokenAuditPanel.vue', [
    'token-audit-panel',
    'token-audit-header',
    'token-audit-body',
    'token-audit-section-context',
    'token-audit-section-messages',
    'token-audit-section-overhead',
  ]],
  ['src/components/chat/TaskProgressDock.vue', ['task-progress-dock', 'task-progress-row']],
  ['src/components/chat/ChecklistPanel.vue', [
    'checklist',
    'checklist-toggle',
    'checklist-panel',
    'checklist-header',
    'checklist-steps',
    'checklist-step',
  ]],
  ['src/components/chat/BackgroundTaskPanel.vue', [
    'background-tasks',
    'background-tasks-toggle',
    'background-tasks-panel',
    'background-tasks-header',
    'background-tasks-list',
    'background-tasks-row',
  ]],
  ['src/components/chat/BackgroundTaskOutputView.vue', [
    'background-tasks-output',
    'background-tasks-command',
  ]],
  ['src/components/chat/TeamCollabPanel.vue', [
    'team-collab',
    'team-collab-toggle',
    'team-collab-panel',
    'team-collab-header',
    'team-collab-list',
    'team-collab-row',
  ]],
];

const staticAnchors = (): string[] =>
  ANCHOR_AREAS.flatMap(([, anchors]) => anchors).filter(anchor => !anchor.includes('${'));

test('SA-1 每个承诺给插件的锚点都真的落在宿主模板里', () => {
  const missing: string[] = [];
  for (const [file, anchors] of ANCHOR_AREAS) {
    const source = read(file);
    for (const anchor of anchors) {
      // 必须连同 `data-slot` 一起匹配：`settings-nav` 这种名字会被 `.settings-navigation` 类名冒充。
      const needle = anchor.includes('${') ? `settings-tab-\${activeTab}` : `data-slot="${anchor}"`;
      if (!source.includes(needle)) missing.push(`${file} → ${anchor}`);
    }
  }
  assert.deepEqual(missing, [], `锚点缺失（插件样式会静默失效）:\n${missing.join('\n')}`);
});

test('SA-2 设置页 13 个页签共用一个动态锚点前缀，值就是页签 key', () => {
  const modal = read('src/views/settings/SettingsModal.vue');
  assert.match(modal, /:data-slot="`settings-tab-\$\{activeTab\}`"/, '页签锚点必须是 settings-tab-<key>');
  // 面板根上的 data-settings-content 是页签身份（测试与调试用），不是样式锚点，也不能删。
  assert.match(modal, /:data-settings-content="activeTab"/, '页签身份属性不能被删');
});

test('SA-3 锚点选择器写得出合法规则，空选择器仍被严格模式拦下', () => {
  for (const name of staticAnchors()) {
    assert.doesNotThrow(
      () => addPluginStyle('anchor-probe', `[data-slot="${name}"] .probe { color: red }`, {scoped: true}),
      `锚点 ${name} 的规则被严格模式误杀`,
    );
  }
  // 负对照：没有锚点的规则必须继续被拦。守卫一旦恒真，上面的「写得出」也就不值钱了。
  assert.throws(
    () => addPluginStyle('anchor-probe', '.probe { color: red }', {scoped: true}),
    /缺少 \[data-lx-region\] 或 \[data-slot\] 锚点/,
  );
});
