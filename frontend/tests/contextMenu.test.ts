/**
 * 右键菜单回归守卫（纯规则 + i18n 接线）。
 *
 * <p><b>钉住的用户可见契约：</b>右键落点决定菜单里出现哪几条命令 —— 正文里选中一段文字要有「复制」，
 * 输入框里没有选区时只出「粘贴/全选」（剪切/复制不出现，不留灰项），右键点在空白处不弹菜单。
 * 另一个契约是文案必须走 i18n：中英文各有一份，组件里不许写死中文。</p>
 *
 * <p>样式与坐标夹取只在组件里用，这里测的是「算出来的项」与「夹取后的坐标」。曲面渲染由
 * 本文件跑在 node 里，不碰 DOM。</p>
 */

import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {test} from 'node:test';
import {fileURLToPath} from 'node:url';
import {nextTick} from 'vue';
import type {AttachmentMenuCommand, ContextMenuContext, ContextMenuCommand, ImageMenuCommand, LocalFileMenuCommand, PageMenuCommand, TextEditCommand} from '../src/utils/contextMenu';
import {
  clampMenuPosition,
  IMAGE_MENU_NAME_ATTR,
  IMAGE_MENU_SRC_ATTR,
  IMAGE_MENU_TARGET_ATTR,
  MESSAGE_ID_ATTR,
  MESSAGE_ROLE_ATTR,
  isTextEditCommand,
  mergePageMenuItems,
  resolveAttachmentMenuItems,
  resolveImageMenuItems,
  resolveLocalFileMenuItems,
  resolveSelectionMenuItems,
  resolveTextMenuItems,
} from '../src/utils/contextMenu';
import {messages} from '../src/i18n/messages';
import {extractLocalFileName} from '../src/utils/localFileLink';
import {resolveViewportSize} from '../src/utils/viewport';

const COMMANDS: readonly TextEditCommand[] = ['cut', 'copy', 'paste', 'selectAll'];
const IMAGE_COMMANDS: readonly ImageMenuCommand[] = ['copyImage', 'saveImage'];
const LOCAL_FILE_COMMANDS: readonly LocalFileMenuCommand[] = ['revealLocalFile'];
const LOCAL_FILE_ALL_COMMANDS: readonly LocalFileMenuCommand[] = [
  'revealLocalFile',
  'copyLocalFile',
  'copyLocalFilePath',
  'copyLocalFileName',
];
const ATTACHMENT_COMMANDS: readonly AttachmentMenuCommand[] = ['previewAttachment', 'revealLocalFile'];

/** 读一个源文件并先做金丝雀校验，避免「路径写错 → 到处都找不到 → 静默变绿」。 */
function readSource(relativeUrl: string, canary: string): string {
  const source = readFileSync(fileURLToPath(new URL(relativeUrl, import.meta.url)), 'utf8');
  assert.ok(source.includes(canary), `读到的不是目标文件（金丝雀未命中）：${relativeUrl}`);
  return source;
}

/** 取落点算出的命令序列；顺便断言只含可用命令、没有禁用占位项。 */
function commands(context: ContextMenuContext): TextEditCommand[] {
  const items = resolveTextMenuItems(context);
  return items.map(item => item.command);
}

// ───────────────────────── 命令可用性 ─────────────────────────

test('CM-1 可编辑 + 有选区：剪切/复制/粘贴/全选四条全出，顺序固定', () => {
  assert.deepEqual(
    commands({editable: true, readOnly: false, hasSelection: true}),
    [...COMMANDS],
    '顺序必须固定为剪切 → 复制 → 粘贴 → 全选'
  );
});

test('CM-2 可编辑 + 无选区：只出粘贴/全选，剪切与复制不占位', () => {
  assert.deepEqual(commands({editable: true, readOnly: false, hasSelection: false}), ['paste', 'selectAll']);
});

test('CM-3 只读输入框：只出复制（有选区时）与全选', () => {
  assert.deepEqual(
    commands({editable: true, readOnly: true, hasSelection: true}),
    ['copy', 'selectAll'],
    '只读框里选区照样能复制，也仍可全选（和系统原生菜单一致），剪切/粘贴不出'
  );
});

test('CM-4 非可编辑 + 有选区：只出复制（正文选中就该能复制）', () => {
  assert.deepEqual(commands({editable: false, readOnly: true, hasSelection: true}), ['copy']);
});

test('CM-5 非可编辑 + 无选区：一条都没有，菜单不弹', () => {
  const items = resolveTextMenuItems({editable: false, readOnly: true, hasSelection: false});
  assert.deepEqual(items, [], '没有可用命令时必须返回空菜单（弹一个全灰的空壳等于噪音）');
});

// ───────────────────────── 坐标夹取 ─────────────────────────

test('CM-6 落点在视口内：坐标原样返回', () => {
  assert.deepEqual(
    clampMenuPosition({x: 100, y: 120}, {width: 160, height: 130}, {width: 1000, height: 800}),
    {x: 100, y: 120}
  );
});

test('CM-7 落点贴着右下角：向左上翻回，不越界', () => {
  assert.deepEqual(
    clampMenuPosition({x: 980, y: 790}, {width: 160, height: 130}, {width: 1000, height: 800}),
    {x: 1000 - 160 - 8, y: 800 - 130 - 8}
  );
});

test('CM-8 落点为负 / 视口比菜单还小：夹到留白边距', () => {
  assert.deepEqual(
    clampMenuPosition({x: -40, y: -20}, {width: 160, height: 130}, {width: 1000, height: 800}),
    {x: 8, y: 8}
  );
  assert.deepEqual(
    clampMenuPosition({x: 5, y: 5}, {width: 400, height: 300}, {width: 200, height: 150}),
    {x: 8, y: 8}
  );
});

// ───────────────────────── i18n 接线 ─────────────────────────

test('CM-9 中英文各有四条命令文案，且不是同一个串', () => {
  for (const locale of ['zh-CN', 'en-US'] as const) {
    const dict = messages[locale].contextMenu as unknown as Record<string, string> | undefined;
    assert.ok(dict, `${locale} 缺少 contextMenu 树`);
    for (const command of COMMANDS) {
      const label = dict[command];
      assert.equal(typeof label, 'string', `${locale} 缺少 contextMenu.${command}`);
      assert.ok(label.trim().length > 0, `${locale} 的 contextMenu.${command} 不能是空串`);
    }
  }
  const zh = messages['zh-CN'].contextMenu as unknown as Record<string, string>;
  const en = messages['en-US'].contextMenu as unknown as Record<string, string>;
  assert.notEqual(zh.copy, en.copy, '中英文必须真的翻译过，不能两边都是中文');
});

test('CM-10 t() 按当前语言取到菜单文案（组件用的就是这条动态 key）', async () => {
  const i18n = await import('../src/i18n/index');
  const {t, setPreference} = i18n.useI18n();
  setPreference('zh-CN');
  await nextTick();
  for (const command of COMMANDS) {
    assert.equal(t(`contextMenu.${command}`), (messages['zh-CN'].contextMenu as Record<string, string>)[command]);
  }
  setPreference('en-US');
  await nextTick();
  assert.equal(t('contextMenu.selectAll'), 'Select all');
});

test('CM-11 组件里不许写死菜单文案（必须走 t()）', () => {
  const source = readFileSync(
    fileURLToPath(new URL('../src/components/common/ContextMenu.vue', import.meta.url)),
    'utf8'
  );
  // 金丝雀：先确认读到的确实是这个组件（文件读错/路径写错时这里先红）
  assert.ok(source.includes('role="menu"'), '读到的不是右键菜单组件');
  assert.ok(source.includes('t(`contextMenu.${item.command}`)'), '菜单项文案必须走 t() 取 i18n');
  // 只看模板：注释里出现「粘贴」是解释行为，渲染出去的文案才是要守的
  const template = source.slice(source.indexOf('<template>'), source.lastIndexOf('</template>'));
  assert.ok(template.length > 0, '没切到模板段，扫描器失效');
  for (const literal of ['剪切', '复制', '粘贴', '全选', 'Cut', 'Copy', 'Paste']) {
    assert.equal(template.includes(literal), false, `模板里出现了写死的文案：${literal}`);
  }
});

// ───────────────────────── 图片菜单（复制图片 / 保存图片） ─────────────────────────

test('IM-1 图片落点恒出两项，顺序固定', () => {
  const items = resolveImageMenuItems();
  assert.deepEqual(
    items.map(item => item.command),
    [...IMAGE_COMMANDS],
    '图片菜单必须恒为「复制图片 → 保存图片」两项，顺序固定'
  );
});

test('IM-1b 本机图片在图片菜单后追加一条「在文件管理器中打开」', () => {
  assert.deepEqual(
    resolveImageMenuItems(true).map(item => item.command),
    [...IMAGE_COMMANDS, ...LOCAL_FILE_COMMANDS],
    '本机图片必须继承文件路径那条右键命令，顺序固定在两项图片命令之后'
  );
  assert.deepEqual(
    resolveImageMenuItems(false).map(item => item.command),
    [...IMAGE_COMMANDS],
    '不知道本机路径的图片（服务端地址）不得凭空多出一条定位项'
  );
});

test('IM-2 命令分组只有一组能走主进程文本白名单', () => {  const members: ContextMenuCommand[] = [...COMMANDS, ...IMAGE_COMMANDS];
  for (const command of members) {
    assert.equal(
      isTextEditCommand(command),
      (COMMANDS as readonly string[]).includes(command),
      `${command} 的分组判错了：图片命令绝不能走 edit:command`
    );
  }
});

test('IM-3 中英文各有图片两项文案，且不是同一个串', () => {
  for (const locale of ['zh-CN', 'en-US'] as const) {
    const dict = messages[locale].contextMenu as unknown as Record<string, string>;
    for (const command of IMAGE_COMMANDS) {
      const label = dict[command];
      assert.equal(typeof label, 'string', `${locale} 缺少 contextMenu.${command}`);
      assert.ok(label.trim().length > 0, `${locale} 的 contextMenu.${command} 不能是空串`);
    }
  }
  const zh = messages['zh-CN'].contextMenu as unknown as Record<string, string>;
  const en = messages['en-US'].contextMenu as unknown as Record<string, string>;
  assert.notEqual(zh.copyImage, en.copyImage, '中英文必须真的翻译过');
  assert.notEqual(zh.copyImage, zh.saveImage, '两项文案不能一样，否则用户分不清');
});

test('IM-4 大图声明图片落点属性，且属性名只有一份（渲染方与探测方共用常量）', () => {
  const lightbox = readSource('../src/components/common/ImageLightbox.vue', 'lx-image-lightbox__image');
  assert.ok(lightbox.includes('v-bind="imageMenuAttrs"'), '大图必须用共用的属性表挂落点');
  // 只看 imageMenuAttrs 那一段：属性名必须逐个来自常量，不许在组件里重写一遍
  const start = lightbox.indexOf('const imageMenuAttrs');
  const end = lightbox.indexOf('});', start);
  assert.ok(start > 0 && end > start, '没找到 imageMenuAttrs 定义，扫描器失效');
  const attrBlock = lightbox.slice(start, end);
  for (const constant of ['IMAGE_MENU_TARGET_ATTR', 'IMAGE_MENU_SRC_ATTR', 'IMAGE_MENU_NAME_ATTR']) {
    assert.ok(attrBlock.includes(constant), `大图缺少落点属性：${constant}`);
  }
  assert.ok(
    lightbox.includes("from '../../utils/contextMenu'"),
    '属性名必须从 utils/contextMenu 导入，不能在组件里重写一遍'
  );
  for (const literal of [IMAGE_MENU_TARGET_ATTR, IMAGE_MENU_SRC_ATTR, IMAGE_MENU_NAME_ATTR]) {
    assert.equal(
      lightbox.includes(`'${literal}'`) || lightbox.includes(`"${literal}"`),
      false,
      `不许在组件里写死属性名字面量：${literal}`
    );
  }
});

test('IM-5 图片探测先于文本探测，且模态框内的菜单挂进 dialog', () => {
  const source = readSource('../src/composables/useContextMenu.ts', 'export const useContextMenu');
  const textProbe = source.indexOf('const openTextMenu');
  const imageCallInTextProbe = source.indexOf('if (openImageMenu(event))', textProbe);
  assert.ok(textProbe > 0 && imageCallInTextProbe > textProbe, '图片落点必须在文本探测之前分流');
  assert.ok(
    source.includes('element.closest(\'dialog\')') || source.includes("element.closest('dialog')"),
    '落在模态 dialog 内必须把浮层挂进 dialog —— body 层的浮层会被 top layer 盖住'
  );
});

test('IM-6 浮层挂载目标是动态的，且命令派发走统一的 runMenuCommand', () => {
  const source = readSource('../src/components/common/ContextMenu.vue', 'role="menu"');
  assert.ok(source.includes('<Teleport :to="mountTarget">'), 'Teleport 目标必须跟着落点走');
  assert.ok(source.includes('state.mountTarget ?? \'body\''), '默认仍然挂 body，文本菜单行为不变');
  assert.equal(source.includes('runTextCommand'), false, '菜单项派发必须走统一的 runMenuCommand');
  assert.equal(
    (source.match(/runMenuCommand\(/g) ?? []).length >= 2,
    true,
    '点击与回车两条路径都必须走 runMenuCommand'
  );
});

test('IM-7 浮层必须是 top layer 的 popover，且先进 top layer 再测量', () => {
  const source = readSource('../src/components/common/ContextMenu.vue', 'role="menu"');
  assert.ok(
    source.includes('popover="manual"'),
    '菜单必须声明 popover="manual"：进了 top layer 才不会被模态 dialog 的 overflow 裁成半截'
  );
  assert.ok(source.includes('showPopover()'), '菜单必须在挂载后调用 showPopover() 把它送进 top layer');
  // 未 showPopover 的 popover 是 display:none，此时测出来的宽高全是 0，夹取坐标会算错
  const shown = source.indexOf('showMenuPopover();');
  const measured = source.indexOf('await settlePosition();');
  assert.ok(shown > 0 && measured > shown, '必须 showMenuPopover() 之后再 settlePosition()，顺序反了就按 0 尺寸夹取');
  assert.ok(
    source.includes('inset: auto'),
    '必须覆盖 popover 的 UA 默认 inset:0 —— 否则内联 left/top 会被居中样式顶掉'
  );
});

// ───────────────────────── 本地文件链接菜单（在文件管理器中打开 / 复制子菜单） ─────────────────────────

test('LF-1 本地文件链接恒出「在文件管理器中打开」与「复制（绝对路径 / 文件名）」两项', () => {
  const items = resolveLocalFileMenuItems();
  assert.deepEqual(
    items.map(item => item.command),
    ['revealLocalFile', 'copyLocalFile'],
    '本地文件链接一级菜单顺序必须固定为：在文件管理器中打开 → 复制'
  );
  assert.deepEqual(
    items[1]?.children?.map(child => child.command),
    ['copyLocalFilePath', 'copyLocalFileName'],
    '复制二级菜单顺序必须固定为：绝对路径 → 文件名'
  );
});

test('LF-1b extractLocalFileName 正确提取文件名与目录名', () => {
  assert.equal(extractLocalFileName('D:\\Code\\LingXi\\src\\ApprovalKindHandler.java'), 'ApprovalKindHandler.java');
  assert.equal(extractLocalFileName('/Users/dev/project/index.ts'), 'index.ts');
  assert.equal(extractLocalFileName('D:/Code/LingXi/docs/'), 'docs');
  assert.equal(extractLocalFileName(''), '');
});

test('LF-2 本地文件命令不走文本编辑白名单', () => {
  for (const command of LOCAL_FILE_ALL_COMMANDS) {
    assert.equal(isTextEditCommand(command), false, `${command} 绝不能走主进程 edit:command`);
  }
});

test('LF-3 中英文都有本地文件定位与复制二级菜单文案', () => {
  const zh = messages['zh-CN'].contextMenu as unknown as Record<string, string>;
  const en = messages['en-US'].contextMenu as unknown as Record<string, string>;
  for (const command of LOCAL_FILE_ALL_COMMANDS) {
    for (const [locale, dict] of [['zh-CN', zh], ['en-US', en]] as const) {
      const label = dict[command];
      assert.equal(typeof label, 'string', `${locale} 缺少 contextMenu.${command}`);
      assert.ok(label.trim().length > 0, `${locale} 的 contextMenu.${command} 不能是空串`);
    }
    assert.notEqual(zh[command], en[command], `contextMenu.${command} 中英文必须真的翻译过`);
  }
  assert.notEqual(zh.revealLocalFile, zh.copyImage, '本地文件命令不能借用图片文案');
});

test('LF-4 链接落点在图片之后、文本之前分流，动作交给 utils/localFileActions', () => {
  const source = readSource('../src/composables/useContextMenu.ts', 'export const useContextMenu');
  const textProbe = source.indexOf('const openTextMenu');
  const imageCall = source.indexOf('if (openImageMenu(event))', textProbe);
  const fileCall = source.indexOf('if (openLocalFileMenu(event))', textProbe);
  assert.ok(imageCall > textProbe, '图片落点必须在文本探测之前分流');
  assert.ok(fileCall > imageCall, '文件链接落点要在图片之后、文本之前分流');
  assert.ok(
    source.includes('runLocalFileAction('),
    '本地文件动作只能走 utils/localFileActions 的唯一入口，不许在组合式函数里另写一份'
  );
  const actions = readSource('../src/utils/localFileActions.ts', 'export async function runLocalFileAction');
  assert.ok(
    actions.includes('revealFileInFolder(path)'),
    '「在文件管理器中打开」必须走平台层的 revealFileInFolder，不能在组合式函数里直接拼 IPC'
  );
  assert.ok(
    source.includes('LOCAL_FILE_PATH_ATTR'),
    '路径属性必须来自 utils/localFileLink 的常量，不许在探测处重写字面量'
  );
});

// ───────────────────────── 会话附件卡片菜单（预览 / 在文件管理器中打开） ─────────────────────────

test('AT-1 纯文本附件出「预览 → 在文件管理器中打开」，二进制附件只剩定位', () => {
  assert.deepEqual(
    resolveAttachmentMenuItems('text').map(item => item.command),
    [...ATTACHMENT_COMMANDS],
    '纯文本附件两个动作都落得了地，顺序固定'
  );
  for (const kind of ['document', 'image', null, undefined, '']) {
    assert.deepEqual(
      resolveAttachmentMenuItems(kind).map(item => item.command),
      ['revealLocalFile'],
      `kind=${String(kind)} 不得出「预览」：预览框只读得懂文本与图，二进制进去只能得到一句报错`
    );
  }
});

test('AT-2 附件菜单文案齐全，且两条命令都不落到主进程文本白名单', () => {
  const zh = messages['zh-CN'].contextMenu as unknown as Record<string, string>;
  const en = messages['en-US'].contextMenu as unknown as Record<string, string>;
  for (const [locale, dict] of [['zh-CN', zh], ['en-US', en]] as const) {
    const label = dict.previewAttachment;
    assert.equal(typeof label, 'string', `${locale} 缺少 contextMenu.previewAttachment`);
    assert.ok(label.trim().length > 0, `${locale} 的 contextMenu.previewAttachment 不能是空串`);
  }
  assert.notEqual(zh.previewAttachment, en.previewAttachment, '中英文必须真的翻译过');
  for (const command of ATTACHMENT_COMMANDS) {
    assert.equal(isTextEditCommand(command), false, `${command} 绝不能走主进程 edit:command`);
  }
});

// ───────────────────────── 页面常驻命令（侧栏对话） ─────────────────────────

const PAGE_COMMAND: PageMenuCommand = 'openSideChat';

test('PC-1 空白处只留页面命令：弹一项「侧栏对话」，不出文本命令', () => {
  const items = mergePageMenuItems(
    resolveTextMenuItems({editable: false, readOnly: true, hasSelection: false}),
    [{command: PAGE_COMMAND}]
  );
  assert.deepEqual(items.map(item => item.command), [PAGE_COMMAND], '空白处只该有页面命令这一项');
});

test('PC-2 编辑区增量追加：文本命令顺序不变，页面命令排在其后', () => {
  const items = mergePageMenuItems(
    resolveTextMenuItems({editable: true, readOnly: false, hasSelection: true}),
    [{command: PAGE_COMMAND}]
  );
  assert.deepEqual(items.map(item => item.command), [...COMMANDS, PAGE_COMMAND]);
});

test('PC-2b 页面没有可用命令时不占位：只剩落点的文本命令', () => {
  const textItems = resolveTextMenuItems({editable: true, readOnly: false, hasSelection: false});
  assert.deepEqual(
    mergePageMenuItems(textItems, []).map(item => item.command),
    ['paste', 'selectAll'],
    '没有当前会话时「侧栏对话」干脆不出，菜单里不留灰项'
  );
});

test('PC-3 页面没登记时菜单口径不变：编辑区只出可用文本命令，空白处仍不弹', () => {
  const editable = resolveTextMenuItems({editable: true, readOnly: false, hasSelection: true});
  assert.deepEqual(mergePageMenuItems(editable, []), editable, '没有页面命令时结果必须与改动前逐项一致');
  assert.deepEqual(
    mergePageMenuItems(resolveTextMenuItems({editable: false, readOnly: true, hasSelection: false}), []),
    [],
    '页面没登记、落点又没有可用文本命令时，没有菜单可弹'
  );
  assert.equal(isTextEditCommand(PAGE_COMMAND), false, '「侧栏对话」必须在渲染层执行，不能落到主进程命令白名单');
});

test('PC-4 中英文都有「侧栏对话」文案', () => {
  const zh = messages['zh-CN'].contextMenu as unknown as Record<string, string>;
  const en = messages['en-US'].contextMenu as unknown as Record<string, string>;
  for (const [locale, dict] of [['zh-CN', zh], ['en-US', en]] as const) {
    const label = dict.openSideChat;
    assert.equal(typeof label, 'string', `${locale} 缺少 contextMenu.openSideChat`);
    assert.ok((label ?? '').trim().length > 0, `${locale} 的 contextMenu.openSideChat 不能是空串`);
  }
  assert.notEqual(zh.openSideChat, en.openSideChat, '中英文必须真的翻译过');
});

// ───────────────────────── 问 AI（选区快照 + 页面命令） ─────────────────────────

const ASK_AI: PageMenuCommand = 'askAi';

test('AA-1 「问 AI」在渲染层执行，不落到主进程文本白名单', () => {
  assert.equal(isTextEditCommand(ASK_AI), false, '「问 AI」若被当作文本命令，会被派发给 IPC edit:command');
  const items = mergePageMenuItems(
    resolveTextMenuItems({editable: false, readOnly: true, hasSelection: true}),
    [{command: ASK_AI}]
  );
  assert.deepEqual(items.map(item => item.command), ['copy', ASK_AI], '正文选区：复制在前，「问 AI」追加在后');
});

test('AA-2 落点快照必须在关闭菜单之前取出，动作靠参数拿选区', () => {
  const source = readSource('../src/composables/useContextMenu.ts', 'const runMenuCommand');
  const runStart = source.indexOf('const runMenuCommand');
  const snapshot = source.indexOf('const target = state.target;', runStart);
  const close = source.indexOf('closeTextMenu();', runStart);
  assert.ok(snapshot > runStart, 'runMenuCommand 必须先取出落点快照');
  assert.ok(close > snapshot, '快照必须在 closeTextMenu 之前取：关闭会清空 state，事后读永远是空');
  assert.ok(source.includes('void action(target);'), '动作必须收到快照参数，不能自己去读 state');
});

test('AA-3 消息落点属性由常量驱动，渲染方与探测方共用同一份', () => {
  const probe = readSource('../src/composables/useContextMenu.ts', 'const readSelectionTarget');
  assert.ok(
    probe.includes('closest(`[${MESSAGE_ROLE_ATTR}]`)'),
    '消息来源要靠角色属性判定：未同步的消息还没有消息 id'
  );
  assert.ok(probe.includes('getAttribute(MESSAGE_ID_ATTR)'), '消息 id 从落点属性读，不许用列表下标反推');
  const item = readSource('../src/components/chat/ChatMessageItem.vue', 'messageTargetAttrs');
  assert.ok(item.includes('v-bind="messageTargetAttrs"'), '消息项必须真的把落点属性挂到 DOM 上');
  assert.ok(
    item.includes('MESSAGE_ROLE_ATTR') && item.includes('MESSAGE_ID_ATTR'),
    '渲染方必须引用同一组常量，不许写字面量'
  );
});

test('AA-4 中英文都有「问 AI」菜单文案与浮层文案', () => {
  for (const locale of ['zh-CN', 'en-US'] as const) {
    const menu = messages[locale].contextMenu as unknown as Record<string, string>;
    assert.ok((menu.askAi ?? '').trim().length > 0, `${locale} 缺少 contextMenu.askAi`);
    const ask = (messages[locale].chat as unknown as Record<string, Record<string, string>>).askAi;
    for (const key of ['title', 'loading', 'copy', 'close', 'ask', 'askPlaceholder', 'clear', 'failed']) {
      assert.ok((ask?.[key] ?? '').trim().length > 0, `${locale} 缺少 chat.askAi.${key}`);
    }
  }
  const zhMenu = messages['zh-CN'].contextMenu as unknown as Record<string, string>;
  const enMenu = messages['en-US'].contextMenu as unknown as Record<string, string>;
  assert.notEqual(zhMenu.askAi, enMenu.askAi, '中英文必须真的翻译过');
});

test('AA-5 「问 AI」跟着选区走，不再由页面登记', () => {
  const target = {
    selectionText: 'batching',
    nearbyText: '',
    sourceKind: 'message' as const,
    sourceRole: 'assistant',
    messageId: '1',
    x: 0,
    y: 0,
  };
  assert.deepEqual(
    resolveSelectionMenuItems(target).map(item => item.command),
    ['askAi'],
    '有选区就该有「问 AI」'
  );
  assert.deepEqual(
    resolveSelectionMenuItems({...target, selectionText: '  '}),
    [],
    '没选区一项都不给，菜单里不留点了没反应的灰项'
  );
  const chat = readSource('../src/views/chat/ChatView.vue', 'registerPageMenu');
  assert.equal(
    chat.includes("command: 'askAi'"),
    false,
    '聊天页不再登记「问 AI」：否则菜单里会出现两条同命令项'
  );
  assert.ok(chat.includes('configureAskAiContext'), '聊天页只提供场景上下文（会话标题），不提供菜单项');
});

// ───────────────────────── 浮层视口口径（任务栏安全区） ─────────────────────────

test('AA-6 浮层视口取「窗口」与「系统可用区」的较小值，贴边最大化不为负偏移放宽', () => {
  const globals = globalThis as unknown as {window?: unknown};
  const previous = globals.window;
  const stubWindow = (
    inner: {w: number; h: number},
    screen: {aw: number; ah: number},
    offset: {x: number; y: number}
  ): void => {
    globals.window = {
      innerWidth: inner.w,
      innerHeight: inner.h,
      screenX: offset.x,
      screenY: offset.y,
      screen: {availWidth: screen.aw, availHeight: screen.ah},
    };
  };
  try {
    // 最大化 1080p：任务栏占掉 48px，innerHeight 仍是 1080，浮层必须按 1032 夹取
    stubWindow({w: 1920, h: 1080}, {aw: 1920, ah: 1032}, {x: 0, y: 0});
    assert.deepEqual(resolveViewportSize(), {width: 1920, height: 1032}, '任务栏那段高度不许算进可用高度');

    // 非最大化的小窗口：窗口比可用区小，取窗口自身，否则浮层会跑到窗口外
    stubWindow({w: 800, h: 600}, {aw: 1920, ah: 1032}, {x: 100, y: 50});
    assert.deepEqual(resolveViewportSize(), {width: 800, height: 600});

    // 贴边最大化时 Windows 可能给出负的边框补偿：按 0 起步，不许把可用高度算大
    stubWindow({w: 1920, h: 1080}, {aw: 1920, ah: 1032}, {x: 0, y: -8});
    assert.deepEqual(resolveViewportSize(), {width: 1920, height: 1032});
  } finally {
    globals.window = previous;
  }
});

test('AA-7 浮层只认 Esc 与关闭按钮两个销毁入口，点空白处不许销毁', () => {
  const source = readSource('../src/components/chat/AskAiPopover.vue', 'handleKeydown');
  assert.ok(source.includes("'Escape'"), 'Esc 必须是销毁入口');
  assert.ok(source.includes('data-testid="ask-ai-close"'), '右上角的关闭按钮必须在');
  assert.equal(source.includes('handlePointerDown'), false, '点空白处不许销毁浮层：用户还在读释义');
  assert.equal(source.includes("addEventListener('pointerdown'"), false, '不许挂 pointerdown 销毁监听');
});

test('AA-8 文件预览的行菜单带「问 AI」，并把右键时的选区一起抛出', () => {
  const preview = readSource('../src/components/common/CodePreview.vue', 'handleLineContextMenu');
  assert.ok(preview.includes('selectionText'), '代码预览要随 line-menu 抛出选区原文，否则只能解释整行');
  const menu = readSource('../src/components/chat/CodeLineMenu.vue', 'line-menu-ask-ai');
  assert.ok(menu.includes("emit('askAi'"), '行菜单要有「问 AI」项并派发命令');
  const panel = readSource('../src/components/chat/FilePreviewPanel.vue', 'askAiFromLineMenu');
  assert.ok(panel.includes("sourceKind: 'code'"), '代码来源标成 code，后端据此措辞');
  assert.ok(panel.includes('nearbyLinesFor'), '必须带上文件内的邻近行作语境：解释代码离不开上下文');
  assert.ok(
    panel.includes('fileName: active.value?.name'),
    '必须把文件名交给模型：光说「这是代码」分不出 Java 还是 YAML，语法只能靠猜'
  );
});

test('AA-9 问 AI 浮层全站唯一：挂在 App，页面里不许再挂一份', () => {
  const app = readSource('../src/App.vue', 'AskAiPopover');
  assert.ok(app.includes('<AskAiPopover />'), '浮层必须挂在 App.vue，文件预览等页面才用得上');
  const chat = readSource('../src/views/chat/ChatView.vue', 'registerPageMenu');
  assert.equal(chat.includes('<AskAiPopover'), false, '页面里不许再挂一份：两处渲染会互相打架');
});
