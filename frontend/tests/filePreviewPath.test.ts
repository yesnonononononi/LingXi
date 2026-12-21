import assert from 'node:assert/strict';
import test from 'node:test';
import {
    isAbsolutePreviewPath,
    relativePreviewPath,
    resolvePreviewPath,
} from '../src/utils/filePreviewPath';

test('绝对地址判据与预览器/读盘同口径：盘符根、UNC、POSIX 根才算绝对', () => {
  assert.equal(isAbsolutePreviewPath('D:/ws/a.ts'), true);
  assert.equal(isAbsolutePreviewPath('D:\\ws\\a.ts'), true);
  assert.equal(isAbsolutePreviewPath('/ws/a.ts'), true);
  assert.equal(isAbsolutePreviewPath('\\\\srv\\share\\a.ts'), true);
  assert.equal(isAbsolutePreviewPath('src/a.ts'), false);
  assert.equal(isAbsolutePreviewPath('./a.ts'), false);
});

test('相对地址按打开时的会话工作目录锚成绝对地址', () => {
  assert.equal(resolvePreviewPath('src/a.ts', 'D:\\ws\\'), 'D:/ws/src/a.ts',
    '工作区目录的反斜杠与尾部分隔符都要归一');
  assert.equal(resolvePreviewPath('./src/a.ts', '/ws'), '/ws/src/a.ts');
  assert.equal(resolvePreviewPath('D:\\ws\\a.ts', '/other'), 'D:\\ws\\a.ts',
    '已是绝对地址时一字不改：服务端落库的路径就是这个写法，归一反而会让差异档位匹配不上');
  assert.equal(resolvePreviewPath('src/a.ts', null), 'src/a.ts',
    '会话没绑工作目录就原样返回，不在这里猜锚点');
});

test('目录树高亮：绝对地址只在当前工作区内还原出相对路径', () => {
  assert.equal(relativePreviewPath('D:/ws/src/a.ts', 'D:/ws'), 'src/a.ts');
  assert.equal(relativePreviewPath('d:/WS/src/a.ts', 'D:/ws'), 'src/a.ts',
    'Windows 盘符与目录名不区分大小写，同一个文件不能判成两个');
  assert.equal(relativePreviewPath('D:/other/src/a.ts', 'D:/ws'), '',
    '别的工作区里的同名相对路径不能点亮');
  assert.equal(relativePreviewPath('src/a.ts', 'D:/ws'), 'src/a.ts',
    '标签地址仍是相对写法时保持原行为');
});
