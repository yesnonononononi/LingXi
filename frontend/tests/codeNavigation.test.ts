import test from 'node:test';
import assert from 'node:assert/strict';
import {
  extractCodeJumpTarget,
  extractImportHints,
  findLocalDefinitions,
  inferReceiverTypes,
  scoreDefinitionLine,
} from '../src/utils/codeNavigation';

/** 按光标所在行取词，与 CodePreview 里 `state.doc.lineAt(pos)` 同口径。 */
const jumpAt = (doc: string, pos: number) => {
  const lineStart = doc.lastIndexOf('\n', pos - 1) + 1;
  const lineEnd = doc.indexOf('\n', pos);
  return extractCodeJumpTarget(doc.slice(lineStart, lineEnd < 0 ? doc.length : lineEnd), pos - lineStart);
};

test('提取光标处导入路径字符串目标（TS/Vue/C++）', () => {
  const tsCode = "import { resolveFileExtensionIcon } from '../utils/fileExtensionIcons';\n";
  const target = jumpAt(tsCode, tsCode.indexOf('fileExtensionIcons') + 3);
  assert.deepEqual(target && { kind: target.kind, rawPath: target.kind === 'import' ? target.rawPath : '' }, {
    kind: 'import',
    rawPath: '../utils/fileExtensionIcons',
  });

  const cppCode = '#include "engine/core.hpp"\n';
  const cppTarget = jumpAt(cppCode, cppCode.indexOf('core') + 1);
  assert.equal(cppTarget?.kind, 'import');
  if (cppTarget?.kind === 'import') {
    assert.equal(cppTarget.rawPath, 'engine/core.hpp');
  }
});

test('提取多语言符号与 import 路径提示（TS / Java / Python / Rust）', () => {
  const tsDoc = "import { formatTitle, parsePath } from './utils/text';\nconst out = formatTitle(x);\n";
  const tsTarget = jumpAt(tsDoc, tsDoc.lastIndexOf('formatTitle') + 2);
  assert.equal(tsTarget?.kind, 'symbol');
  if (tsTarget?.kind === 'symbol') {
    assert.equal(tsTarget.symbol, 'formatTitle');
    // 提示是全文扫描，与取词分开算：悬停时只取词，不承担全文代价
    assert.deepEqual(extractImportHints(tsDoc, tsTarget.symbol), ['./utils/text']);
  }

  // export 语句不得把后面 import 的模块认成自己的提示
  const unrelated = "export const X = 1;\nimport { helper } from './helper';\n";
  assert.deepEqual(extractImportHints(unrelated, 'X'), []);

  const javaDoc = 'package com.demo;\nimport com.demo.service.OrderService;\nclass A { OrderService s; }\n';
  assert.deepEqual(extractImportHints(javaDoc, 'OrderService'), [
    'com.demo.service.OrderService',
    'com.demo.OrderService',
  ]);

  const pyDoc = 'from .helpers import build_plan\nbuild_plan()\n';
  assert.deepEqual(extractImportHints(pyDoc, 'build_plan'), ['./helpers']);

  const rsDoc = 'use crate::code_navigation::{CodeDefinitionRequest, resolve_definitions};\n';
  assert.deepEqual(extractImportHints(rsDoc, 'CodeDefinitionRequest'), ['crate::code_navigation']);
});

test('跳过关键字并在当前文件内定位定义行（排除当前行）', () => {
  const doc = [
    'const helper = (x: number) => x + 1;',
    'function runTask() {',
    '  return helper(42);',
    '}',
  ].join('\n');

  // 关键字不触发跳转
  assert.equal(jumpAt(doc, doc.indexOf('return') + 2), null);

  // 调用处定位到第 1 行定义
  const hits = findLocalDefinitions(doc, 'helper', 3);
  assert.equal(hits.length, 1);
  assert.equal(hits[0].line, 1);

  // 站在定义本身时不重复跳到自己
  assert.equal(findLocalDefinitions(doc, 'helper', 1).length, 0);
});

test('定义行权重与 Rust 侧共用同一组向量', () => {
  const cases: Array<[string, string, number]> = [
    ['export function formatTitle(s: string) {', 'formatTitle', 3],
    ['export const helper = (x: number) => x;', 'helper', 2],
    ['  public void createOrder() {', 'createOrder', 2],
    ['  handleClick() {', 'handleClick', 1],
    ['  def build_plan(x):', 'build_plan', 3],
    ['  fn resolve_definitions(', 'resolve_definitions', 3],
    ['  func (r *Repo) Foo(', 'Foo', 3],
    ["  import { helper } from './h';", 'helper', 0],
    ['  return helper(42);', 'helper', 0],
    ['  let total = helper(1);', 'helper', 0],
    ['  OrderService s = new OrderService();', 'OrderService', 0],
  ];
  for (const [line, symbol, expected] of cases) {
    assert.equal(scoreDefinitionLine(line, symbol), expected, `${line} → ${symbol}`);
  }
});

test('成员调用识别接收者与调用形态，并按通用声明形态反查类型导入提示', () => {
  const javaDoc = [
    'package com.summit.lx.acp.api;',
    'import com.summit.lx.acp.application.LocalAcpAgentScanner;',
    'public class AcpPeerController {',
    '    private final LocalAcpAgentScanner scanner;',
    '    public void discover() {',
    '        scanner.scan();',
    '    }',
    '}',
  ].join('\n');
  const target = jumpAt(javaDoc, javaDoc.indexOf('scan()') + 2);
  assert.equal(target?.kind, 'symbol');
  if (target?.kind === 'symbol') {
    assert.equal(target.symbol, 'scan');
    assert.equal(target.receiver, 'scanner');
    assert.equal(target.isCall, true);
    assert.deepEqual(inferReceiverTypes(javaDoc, 'scanner'), ['LocalAcpAgentScanner']);
    const hints = extractImportHints(javaDoc, target.symbol, target.receiver);
    // 只生成真实类型 hint（含同包类型），不为小写变量/方法名生成伪包路径（如 com.summit.lx.acp.api.scanner / .scan）
    assert.deepEqual(hints, [
      'com.summit.lx.acp.application.LocalAcpAgentScanner',
      'com.summit.lx.acp.api.LocalAcpAgentScanner',
    ]);
  }

  // 后置类型与构造赋值形态（TS / Rust / Python 等通用）
  const tsDoc = "import { OrderRepo } from './repo';\nfunction f(repo: OrderRepo) { return repo.save(); }\n";
  assert.deepEqual(inferReceiverTypes(tsDoc, 'repo'), ['OrderRepo']);
  assert.deepEqual(extractImportHints(tsDoc, 'save', 'repo'), ['./repo']);

  const ctorDoc = 'const svc = new BillingClient();\nsvc.charge();\n';
  assert.deepEqual(inferReceiverTypes(ctorDoc, 'svc'), ['BillingClient']);

  // 泛型调用同样识别为调用形态
  const genericCall = jumpAt('client.fetch<User>(id);', 9);
  assert.equal(genericCall?.kind, 'symbol');
  if (genericCall?.kind === 'symbol') {
    assert.equal(genericCall.symbol, 'fetch');
    assert.equal(genericCall.receiver, 'client');
    assert.equal(genericCall.isCall, true);
  }

  // this.scan() 不把 this 当作外部接收者
  const selfTarget = jumpAt('this.scan();', 6);
  assert.equal(selfTarget?.kind, 'symbol');
  if (selfTarget?.kind === 'symbol') {
    assert.equal(selfTarget.receiver, undefined);
    assert.equal(selfTarget.isCall, true);
  }
});
