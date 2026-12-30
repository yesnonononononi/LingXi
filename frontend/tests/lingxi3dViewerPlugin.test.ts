import assert from 'node:assert/strict';
import {test} from 'node:test';
import {selectModelContent} from '../../plugins/lingxi-3d-viewer/src/claim';
import {EditHistory, type HistoryEntry} from '../../plugins/lingxi-3d-viewer/src/editHistory';
import {is3DModelPath, SUPPORTED_3D_EXTENSIONS} from '../../plugins/lingxi-3d-viewer/src/host';
import {declarePreviewPanelSlots, type PreviewPanelContentOwner} from '../src/extensions';
import {resolveChainMatch} from '../src/extensions/slots/dispatch';
import {SlotRegistry} from '../src/extensions/slots/registry';

/**
 * 3D 视图插件的预览面板认领契约。
 *
 * <p>链式槽位只认「非 null 即命中」，`select` 不抢时必须返回 `null`；写成 `false` 会让预览面板
 * 里所有非 3D 标签（markdown / 图片 / 计划 / 新标签页）都被认领成空占位。</p>
 */
const registry = new SlotRegistry();
declarePreviewPanelSlots(registry);
registry.contribute(
  'preview.panel.content',
  {
    key: 'model-3d-claim',
    priority: 15,
    select: selectModelContent as never,
    component: {} as never,
  },
  'lingxi-3d-viewer',
);

function owner(kind: string, tab?: Partial<PreviewPanelContentOwner['tab']>): PreviewPanelContentOwner {
  return {
    kind: kind as PreviewPanelContentOwner['kind'],
    isDark: true,
    sessionId: null,
    tab: tab ? ({key: 'k', kind, targetId: 't', title: 't', ...tab} as never) : null,
    tabs: [],
    actions: {} as never,
  };
}

function claim(instance: PreviewPanelContentOwner) {
  return resolveChainMatch(registry.listEntries('preview.panel.content'), instance);
}

test('3D 文件标签被认领：按地址后缀判定', () => {
  for (const ext of SUPPORTED_3D_EXTENSIONS) {
    const hit = claim(owner('file', {address: `D:/repo/assets/sample${ext}`}));
    assert.equal(hit?.entry.key, 'lingxi-3d-viewer/model-3d-claim', `${ext} 应被认领`);
  }
  assert.equal(is3DModelPath('D:/repo/assets/scene.GLB'), true);
});

test('非 3D 标签不被认领（select 必须返回 null，不能是 false）', () => {
  assert.equal(selectModelContent(owner('file', {address: 'D:/repo/readme.md'})), null);
  assert.equal(claim(owner('file', {address: 'D:/repo/readme.md', title: 'readme.md'})), undefined);
  assert.equal(claim(owner('file', {address: 'D:/repo/shot.png', title: 'shot.png'})), undefined);
  assert.equal(claim(owner('new')), undefined);
  assert.equal(claim(owner('plan', {title: '计划书'})), undefined);
  assert.equal(claim(owner('review')), undefined);
  // 别的插件的标签不该被 3D 插件抢
  assert.equal(claim(owner('plugin', {pluginId: 'lingxi-terminal'})), undefined);
});

test('本插件的 3D 标签被认领', () => {
  const hit = claim(owner('plugin', {pluginId: 'lingxi-3d-viewer'}));
  assert.equal(hit?.entry.key, 'lingxi-3d-viewer/model-3d-claim');
  assert.equal(hit?.matched, 'model');
});

test('链式槽位把 false 也当未命中（宿主对历史误用的兜底）', () => {
  const loose = new SlotRegistry();
  loose.declareSlot('preview.panel.content', {kind: 'chain'});
  loose.contribute(
    'preview.panel.content',
    {key: 'legacy', priority: 15, select: (() => false) as never, component: {} as never},
    'legacy-plugin',
  );
  assert.equal(resolveChainMatch(loose.listEntries('preview.panel.content'), owner('new') as never), undefined);
});

const historyEntry = (n: number): HistoryEntry =>
  ({kind: 'transform', target: {} as never, before: n as never, after: n as never});

test('EditHistory 记栈：超容量丢最旧、撤销后可重做、新操作清空重做栈', () => {
  const history = new EditHistory(2);
  const first = historyEntry(1);
  const second = historyEntry(2);
  const third = historyEntry(3);
  history.push(first);
  history.push(second);
  history.push(third);

  assert.equal(history.undo(), third, '撤销弹最新一条');
  assert.equal(history.canRedo, true);
  assert.equal(history.undo(), second, '容量 2 时最旧的 first 已被丢弃');
  assert.equal(history.undo(), null, '栈空后撤销不再给出条目');

  assert.equal(history.redo(), second);
  assert.equal(history.redo(), third);
  assert.equal(history.redo(), null);

  history.undo();
  history.push(first);
  assert.equal(history.canRedo, false, '记新操作后重做栈必须清空');

  history.clear();
  assert.deepEqual([history.canUndo, history.canRedo], [false, false]);
});
