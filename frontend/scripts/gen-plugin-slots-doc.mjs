#!/usr/bin/env node
/**
 * 生成插件指南里的槽位总表。
 *
 * <p>槽位契约的真源是 `src/extensions/points/*.ts` 的 `SlotMap` 与 `src/types/*Slots.ts` 的
 * props 接口。手抄进文档必然落后于代码，所以表格由本脚本生成写进 `plugins/README.md` 的标记区块，
 * 人工只维护区块外的补遗说明。</p>
 *
 * 用法：
 *   node scripts/gen-plugin-slots-doc.mjs            # 重写 README 里的生成区块
 *   node scripts/gen-plugin-slots-doc.mjs --check    # 只校验，过期时退出码 1
 *   node scripts/gen-plugin-slots-doc.mjs --stdout   # 打印生成结果，不落盘
 */
import {readdirSync, readFileSync, writeFileSync} from 'node:fs';
import {dirname, join, resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import ts from 'typescript';

const frontendRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const pointsDir = join(frontendRoot, 'src', 'extensions', 'points');
const typesDir = join(frontendRoot, 'src', 'types');
const guidePath = resolve(frontendRoot, '..', 'plugins', 'README.md');

const BEGIN = '<!-- slot-table:begin 由 npm run plugins:docs 生成，勿手改 -->';
const END = '<!-- slot-table:end -->';

/** 输出顺序与领域名是文档编排，不是契约；新增 points 文件时在这里登记。 */
const GROUPS = [
  ['chatDomainSlots.ts', '对话主链路'],
  ['structureSlots.ts', '结构点'],
  ['legacySlots.ts', '消息与任务'],
  ['previewPanelSlots.ts', '预览面板'],
  ['settingsAndModelSlots.ts', '设置与模型'],
  ['statsAndShellSlots.ts', '统计与停靠'],
];

const squeeze = text => text.replace(/\s+/g, ' ').trim();

/** 取节点 JSDoc 正文（块注释内的纯文本，去掉标签与换行）。 */
function docText(node) {
  const comment = node.jsDoc?.[0]?.comment;
  const raw = Array.isArray(comment) ? comment.map(part => part.text ?? '').join('') : comment ?? '';
  return squeeze(raw.replace(/<[^>]+>/g, ''));
}

/** JSDoc 首句，超长按 `max` 截断；截断后补上被切掉的左右括号，避免半个括号。 */
function summary(node, max) {
  const text = docText(node);
  if (!text) return '';
  let first = text.split(/[。；;]/)[0].replace(/。$/, '');
  if (first.length > max) first = `${first.slice(0, max)}…`;
  const open = (first.match(/\uFF08/g) ?? []).length;
  const close = (first.match(/\uFF09/g) ?? []).length;
  return open > close ? `${first}${'\uFF09'.repeat(open - close)}` : first;
}

/** 字段注释内只用半角括号，否则与外层注释括号嵌在一起没法读。 */
const flattenNote = note => note.replace(/\uFF08/g, '(').replace(/\uFF09/g, ')');

/** 表格单元格：竖线与换行不转义会把行搞成两列。 */
const cell = text => text.replace(/\|/g, '\\|').replace(/\r?\n/g, ' ');

function parseSource(filePath) {
  return ts.createSourceFile(filePath, readFileSync(filePath, 'utf8'), ts.ScriptTarget.Latest, true);
}

/** 建立 `src/types/*Slots.ts` 的 interface 索引：真源里的 owner props 定义。 */
function buildInterfaceIndex() {
  const index = new Map();
  for (const file of readdirSync(typesDir).filter(name => name.endsWith('Slots.ts'))) {
    const source = parseSource(join(typesDir, file));
    const visit = node => {
      if (ts.isInterfaceDeclaration(node)) {
        index.set(node.name.text, {members: node.members, doc: summary(node, 60), file});
      }
      ts.forEachChild(node, visit);
    };
    visit(source);
  }
  return index;
}

/** `Record<string, never>` 这类空契约渲染成破折号，别在表格里制造噪音。 */
const isEmptyContract = text => /^Record<\s*string\s*,\s*never\s*>$/.test(text);

function renderFields(members, ctx, depth) {
  if (!members.length) return '—';
  return members
    .map(member => {
      const name = member.name.getText();
      const optional = member.questionToken ? '?' : '';
      const type = squeeze(member.type ? member.type.getText() : 'unknown').replace(/^readonly\s+/, '');
      const note = flattenNote(summary(member, 24));
      // 字段类型若指向本仓 props 接口，展开一层（公告牌式引用对没源码的读者没有意义）。
      const nested = ctx.interfaces.get(type);
      const expanded = depth === 0 && nested ? ` → ${renderFields(nested.members, ctx, depth + 1)}` : '';
      return `\`${name}${optional}: ${type}\`${note ? `（${note}）` : ''}${expanded}`;
    })
    .join('、');
}

function renderOwner(ownerNode, ctx) {
  if (!ownerNode) return '—';
  if (ts.isTypeLiteralNode(ownerNode)) return renderFields(ownerNode.members, ctx, 0);
  if (ts.isTypeReferenceNode(ownerNode)) {
    if (isEmptyContract(squeeze(ownerNode.getText()))) return '—';
    const name = ownerNode.typeName.getText();
    const iface = ctx.interfaces.get(name);
    if (iface) return renderFields(iface.members, ctx, 0);
    return `\`${squeeze(ownerNode.getText())}\``;
  }
  const text = squeeze(ownerNode.getText());
  return isEmptyContract(text) ? '—' : `\`${text}\``;
}

/** `SlotMap` 成员没写 JSDoc 时回落到 owner 接口自己的注释（`types/*Slots.ts`）。 */
function slotSummary(member, ownerNode, ctx) {
  const own = summary(member, 64);
  if (own) return own;
  if (ownerNode && ts.isTypeReferenceNode(ownerNode)) {
    return ctx.interfaces.get(ownerNode.typeName.getText())?.doc ?? '';
  }
  return '';
}

/** 从 `{readonly kind: 'single'; readonly owner: …}` 里取 kind 与 owner 成员。 */
function readSlotShape(typeNode) {
  if (!typeNode || !ts.isTypeLiteralNode(typeNode)) return {};
  const kindMember = typeNode.members.find(member => member.name?.getText() === 'kind');
  const ownerMember = typeNode.members.find(member => member.name?.getText() === 'owner');
  return {
    kind: kindMember?.type ? squeeze(kindMember.type.getText()).replace(/^['"]|['"]$/g, '') : '—',
    owner: ownerMember?.type,
  };
}

function parseSlotMap(file) {
  const source = parseSource(join(pointsDir, file));
  const slots = [];
  const visit = node => {
    if (ts.isInterfaceDeclaration(node) && node.name.text === 'SlotMap') {
      for (const member of node.members) {
        const {kind, owner} = readSlotShape(member.type);
        slots.push({name: member.name.getText().replace(/^['"]|['"]$/g, ''), kind, owner, member});
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(source);
  return slots;
}

function renderTable(slots, ctx) {
  const rows = slots.map(slot => {
    const owner = cell(renderOwner(slot.owner, ctx));
    const doc = cell(slotSummary(slot.member, slot.owner, ctx) || '—');
    return `| \`${slot.name}\` | ${slot.kind} | ${owner} | ${doc} |`;
  });
  return ['| 槽位 | kind | owner props | 说明 |', '| --- | --- | --- | --- |', ...rows].join('\n');
}

export function generateSlotTable() {
  const ctx = {interfaces: buildInterfaceIndex()};
  const sections = GROUPS.map(([file, label]) => {
    const slots = parseSlotMap(file);
    return {file, label, slots, markdown: `**${label}**（\`${file}\`，${slots.length} 个）\n\n${renderTable(slots, ctx)}`};
  });
  const total = sections.reduce((sum, section) => sum + section.slots.length, 0);
  const body = [
    `共 **${total}** 个槽位，下表由脚本读 \`src/extensions/points/*.ts\` 与 \`src/types/*Slots.ts\` 生成：`,
    ...sections.map(section => section.markdown),
  ].join('\n\n');
  return {total, body, sections};
}

function replaceBlock(text, block) {
  const start = text.indexOf(BEGIN);
  const end = text.indexOf(END);
  if (start < 0 || end < start) {
    throw new Error(`插件指南里找不到生成区块标记：${BEGIN} … ${END}`);
  }
  return `${text.slice(0, start + BEGIN.length)}\n\n${block}\n\n${text.slice(end)}`;
}

function main() {
  const args = new Set(process.argv.slice(2));
  const {total, body} = generateSlotTable();

  if (args.has('--stdout')) {
    process.stdout.write(`${body}\n`);
    return;
  }

  const guide = readFileSync(guidePath, 'utf8');
  const next = replaceBlock(guide, body);

  if (args.has('--check')) {
    if (next !== guide) {
      console.error(`插件指南的槽位表已过期（当前契约共 ${total} 个槽位），跑 npm run plugins:docs 重新生成。`);
      process.exit(1);
    }
    console.log(`插件指南槽位表与契约一致（${total} 个槽位）。`);
    return;
  }

  if (next === guide) {
    console.log(`插件指南槽位表无变化（${total} 个槽位）。`);
    return;
  }
  writeFileSync(guidePath, next, 'utf8');
  console.log(`插件指南槽位表已更新（${total} 个槽位）。`);
}

main();
