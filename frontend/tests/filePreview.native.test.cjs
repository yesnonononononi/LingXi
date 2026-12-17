const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { EventEmitter } = require('node:events');
const { resolveContainedFile, resolvePreviewFile, resolveAbsoluteFile, readTextPreview, readImagePreview, imageMimeForPreview, readWorkspaceAttachment, readWorkspaceImage, openSessionAttachment, materializeSessionAttachment, sanitizeAttachmentFileName, resolveLocalBase, registerFilePreview, clearWorkspaceRootCache, MAX_BYTES, MENTION_ATTACHMENT_MAX_BYTES, MENTION_IMAGE_MAX_BYTES } = require('../electron/file-preview.cjs');
const { localHostId, clearBackendCache } = require('../electron/host-identity.cjs');

/**
 * 假后端的身份响应。
 *
 * <p>`hostId` 取本机真实值，模拟「后端就跑在这台机器上」：文件预览靠两端机器标识相等判定同机，
 * 不是靠地址回环，所以假后端也必须答上来。</p>
 */
async function localIdentity() {
  return {instanceId: 'test-instance', fingerprint: 'test-fingerprint', hostId: await localHostId()};
}

/** 工作目录有 30s 缓存，用例之间必须清掉，否则前一个用例的宿主目录会漏到下一个。 */
function freshCache() {
  clearWorkspaceRootCache();
}

async function fixture(t) {
  freshCache();
  const parent = path.resolve(__dirname, '../node_modules/.tmp');
  await fs.mkdir(parent, { recursive: true });
  const directory = await fs.mkdtemp(path.join(parent, 'file-preview-test-'));
  t.after(async () => {
    assert.equal(path.dirname(directory), parent);
    await fs.rm(directory, { recursive: true, force: true });
  });
  const root = path.join(directory, 'workspace');
  await fs.mkdir(root);
  await fs.writeFile(path.join(root, 'sample.java'), 'class 示例 {\n  String name = "你好";\n}\n');
  return { directory, root };
}

test('读取中文源码和 UTF-16，超出大小或行数时截断，二进制明确拒绝', async t => {
  const { root } = await fixture(t);
  assert.match((await readTextPreview(path.join(root, 'sample.java'))).content, /你好/);
  await fs.writeFile(path.join(root, 'utf16.txt'), Buffer.concat([Buffer.from([0xff, 0xfe]), Buffer.from('中文内容', 'utf16le')]));
  const utf16 = await readTextPreview(path.join(root, 'utf16.txt'));
  assert.equal(utf16.content, '中文内容');
  assert.equal(utf16.encoding, 'UTF-16LE');
  await fs.writeFile(path.join(root, 'big.txt'), 'a'.repeat(MAX_BYTES + 100));
  const big = await readTextPreview(path.join(root, 'big.txt'));
  assert.equal(big.truncated, true);
  assert.equal(big.content.length, MAX_BYTES);
  await fs.writeFile(path.join(root, 'lines.txt'), 'line\n'.repeat(4000));
  const lines = await readTextPreview(path.join(root, 'lines.txt'));
  assert.equal(lines.truncated, true);
  assert.equal(lines.content.split('\n').length, 3000);
  await fs.writeFile(path.join(root, 'binary.bin'), Buffer.from([0, 1, 2, 3]));
  await assert.rejects(readTextPreview(path.join(root, 'binary.bin')), /二进制/);
});

test('图片按扩展名分流成字节预览，空文件明确拒绝，open 放行图片', async t => {
  const { root } = await fixture(t);
  const pngPath = path.join(root, 'shot.PNG');
  const pngBytes = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x2a, 0x2a]);
  await fs.writeFile(pngPath, pngBytes);
  assert.equal(imageMimeForPreview(pngPath), 'image/png', '扩展名大小写不敏感');
  assert.equal(imageMimeForPreview(path.join(root, 'note.bin')), null, '未命中白名单仍走文本读取');
  assert.equal((await readTextPreview(path.join(root, 'sample.java'))).kind, 'text');
  await fs.writeFile(path.join(root, 'empty.png'), '');
  await assert.rejects(readImagePreview(path.join(root, 'empty.png'), 'image/png'), /为空/);

  const handlers = new Map();
  const opened = [];
  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};
  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async file => { opened.push(file); return ''; }, showItemInFolder: () => {} },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);
  const event = { sender };
  // 绝对路径直读，不触达会话与本地服务
  const image = await handlers.get('file-preview:read')(event, { path: pngPath, watchKey: 'img-tab', watch: false });
  assert.equal(image.ok, true);
  assert.equal(image.data.kind, 'image');
  assert.equal(image.data.mime, 'image/png');
  assert.deepEqual([...image.data.bytes], [...pngBytes]);
  const text = await handlers.get('file-preview:read')(event, { path: path.join(root, 'sample.java'), watchKey: 'text-tab', watch: false });
  assert.equal(text.data.kind, 'text');

  const openImage = await handlers.get('file-preview:open')(event, { path: pngPath });
  assert.equal(openImage.ok, true, '图片要能交给系统看图工具');
  assert.equal(opened.length, 1);
});

test('相对路径仍被工作区约束：拒绝目录穿越与目录联接', async t => {
  const { directory, root } = await fixture(t);
  const file = await resolveContainedFile(root, 'sample.java');
  assert.equal(file, await fs.realpath(path.join(root, 'sample.java')));
  const outside = path.join(directory, 'outside');
  await fs.mkdir(outside);
  await fs.writeFile(path.join(outside, 'secret.txt'), 'secret');
  await assert.rejects(resolveContainedFile(root, '../outside/secret.txt'), /工作目录/);
  await fs.symlink(outside, path.join(root, 'link'), process.platform === 'win32' ? 'junction' : 'dir');
  await assert.rejects(resolveContainedFile(root, 'link/secret.txt'), /实际位置/);
});

test('绝对路径整机放行：工作区外的文件可读，目录仍被拒绝', async t => {
  const { directory, root } = await fixture(t);
  const outside = path.join(directory, 'outside');
  await fs.mkdir(outside);
  const target = path.join(outside, 'secret.txt');
  await fs.writeFile(target, '整机只读');

  // 这是本次放开的核心：绝对路径不再受工作区约束
  assert.equal(await resolvePreviewFile(root, target), await fs.realpath(target));
  assert.equal((await readTextPreview(await resolvePreviewFile(root, target))).content, '整机只读');
  assert.equal(await resolveAbsoluteFile(target), await fs.realpath(target));

  // 目录不是文件，仍然拒绝
  await assert.rejects(resolveAbsoluteFile(outside), /不是文件/);
  // 不存在的绝对路径必须报错，而不是静默放行
  await assert.rejects(resolveAbsoluteFile(path.join(outside, 'nope.txt')), /ENOENT|不存在/);
});

test('相对路径锚定工作区，绝对路径走整机放行 —— 两条路的分派点', async t => {
  const { root } = await fixture(t);
  // 相对路径：锚在工作区
  assert.equal(await resolvePreviewFile(root, 'sample.java'), await fs.realpath(path.join(root, 'sample.java')));
  // 绝对路径：不受 root 影响，即使传入一个与 root 无关的目录
  const other = path.join(root, '..', 'sample.java');
  await fs.writeFile(other, 'root 之外的同名文件');
  assert.equal(await resolvePreviewFile(root, other), await fs.realpath(other));
  assert.equal((await readTextPreview(await resolvePreviewFile(root, other))).content, 'root 之外的同名文件');
  // 空路径与 NUL 一律拒绝
  await assert.rejects(resolvePreviewFile(root, ''), /不能为空/);
  await assert.rejects(resolvePreviewFile(root, 'a\0b'), /不能为空/);
});

test('整机放行后仍拒绝用默认程序打开可执行类文件（纵深防御，防 Windows 当脚本执行）', async t => {
  const { directory, root } = await fixture(t);
  const outside = path.join(directory, 'outside');
  await fs.mkdir(outside);
  const handlers = new Map();
  const opened = [];
  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};
  t.mock.method(global, 'fetch', async url => ({
    ok: true,
    json: async () => ({ code: 1, data: String(url).endsWith('/config/current') ? { type: 'LOCAL' }
      : String(url).includes('/session/') ? { workspaceId: '1234567890123456789' }
        : { hostDir: root } }),
  }));
  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async file => { opened.push(file); return ''; }, showItemInFolder: () => {} },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);
  const event = { sender };
  const open = handlers.get('file-preview:open');

  // 工作区外的脚本文件：路径已被放行，但扩展名白名单必须仍拦住 open
  const script = path.join(outside, 'payload.js');
  await fs.writeFile(script, 'alert(1)');
  const blocked = await open(event, { sessionId: '1234567890123456788', baseUrl: 'http://localhost:8088', path: script });
  assert.equal(blocked.ok, false, '整机放行的是「读」，不是「交给系统程序执行」');
  assert.match(blocked.error, /定位/);
  assert.equal(opened.length, 0);

  // 对照：安全扩展名在工作区外可以打开
  const java = path.join(outside, 'Sample.java');
  await fs.writeFile(java, 'class Sample {}');
  const allowed = await open(event, { sessionId: '1234567890123456788', baseUrl: 'http://localhost:8088', path: java });
  assert.equal(allowed.ok, true);
  assert.equal(opened.length, 1);
});

test('同机判据：只有后端跑在本机才允许读客户端磁盘', async t => {
  // 地址形状不合法的输入在访问网络前就被拒
  for (const url of ['http://localhost:8088/proxy', 'http://user:pass@localhost:8088', 'file:///C:/']) {
    await assert.rejects(() => resolveLocalBase(url), /无法识别的后端地址/);
  }

  const identity = await localIdentity();
  let remoteHostId = identity.hostId;
  t.mock.method(global, 'fetch', async () => ({
    ok: true,
    json: async () => ({ code: 1, data: { ...identity, hostId: remoteHostId } }),
  }));

  clearBackendCache();
  if (identity.hostId) {
    assert.equal(await resolveLocalBase('http://127.0.0.1:8088'), 'http://127.0.0.1:8088',
      '两端机器标识相等即同机');
  }

  // 同一个地址改口说自己在另一台机器：即使是回环也必须拒，这正是旧判据漏掉的情况
  remoteHostId = 'ffffffffffffffff';
  clearBackendCache();
  await assert.rejects(() => resolveLocalBase('http://127.0.0.1:8088'), /不在这台机器/);
});

test('原生接口校验会话环境，文件替换后通知刷新，关闭标签释放监听', async t => {
  const { root } = await fixture(t);
  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = (channel, data) => sender.emit(channel, data);
  const handlers = new Map();
  let hostDir = root;
  const identity = await localIdentity();
  t.mock.method(global, 'fetch', async url => ({
    ok: true,
    json: async () => ({ code: 1, data: String(url).endsWith('/remote/identity') ? identity
      : String(url).includes('/session/') ? { workspaceId: '1234567890123456789' } : { hostDir } }),
  }));
  const opened = [];
  const revealed = [];
  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async file => { opened.push(file); return ''; }, showItemInFolder: file => revealed.push(file) },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);
  const event = { sender };
  const request = { sessionId: '1234567890123456788', baseUrl: 'http://localhost:8088', path: 'sample.java', watchKey: 'test-tab' };
  const read = handlers.get('file-preview:read');
  const first = await read(event, request);
  assert.equal(first.ok, true);
  assert.ok(first.data.watchId);
  const changed = new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('文件变化通知超时')), 3000);
    sender.once('file-preview:changed', data => { clearTimeout(timer); resolve(data); });
  });
  await fs.writeFile(path.join(root, 'replacement.java'), 'class Updated {}');
  await fs.rename(path.join(root, 'replacement.java'), path.join(root, 'sample.java'));
  assert.equal((await changed).watchId, first.data.watchId);
  const refreshed = await read(event, request);
  assert.equal(refreshed.data.content, 'class Updated {}');
  assert.equal(refreshed.data.watchId, first.data.watchId);
  assert.equal((await handlers.get('file-preview:open')(event, request)).ok, true);
  assert.equal((await handlers.get('file-preview:reveal')(event, request)).ok, true);
  assert.equal(opened.length, 1);
  assert.equal(revealed.length, 1);
  await fs.writeFile(path.join(root, 'script.js'), 'alert(1)');
  assert.equal((await handlers.get('file-preview:open')(event, { ...request, path: 'script.js' })).ok, false);
  assert.equal(opened.length, 1);
  // 沙箱只是执行环境，不等于「文件在别处」：同一个宿主目录照样可读可 watch。
  // 变异：把 `resolveWorkspaceFile` 里按 config.type 分流的分支加回去 → 这里会红。
  assert.equal((await read(event, request)).ok, true, '沙箱会话也必须能预览宿主文件');
  // 真正的前置条件是「有宿主目录」；缺失才拒绝（缓存按 sessionId 记 30s，改后端结果前先清掉）
  hostDir = '';
  freshCache();
  assert.match((await read(event, request)).error, /工作目录/);
  hostDir = root;
  freshCache();
  assert.equal((await read({ sender: {} }, request)).ok, false);
  assert.equal((await handlers.get('file-preview:unwatch')(event, first.data.watchId)).ok, true);
  let notifications = 0;
  sender.on('file-preview:changed', () => { notifications++; });
  await fs.writeFile(path.join(root, 'sample.java'), 'class Closed {}');
  await new Promise(resolve => setTimeout(resolve, 300));
  assert.equal(notifications, 0);
});

test('未指定工作区的会话或无会话时，绝对路径仍可正常预览、打开与定位，不依赖本地后端与工作区', async t => {
  const { directory } = await fixture(t);
  const outside = path.join(directory, 'standalone');
  await fs.mkdir(outside);
  const targetFile = path.join(outside, 'Standalone.java');
  await fs.writeFile(targetFile, 'public class Standalone {}');

  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};
  const handlers = new Map();
  let fetchCount = 0;
  t.mock.method(global, 'fetch', async () => {
    fetchCount++;
    throw new Error('绝对路径预览不应触发后端接口请求');
  });

  const opened = [];
  const revealed = [];
  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async file => { opened.push(file); return ''; }, showItemInFolder: file => revealed.push(file) },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);

  const event = { sender };
  const read = handlers.get('file-preview:read');
  const open = handlers.get('file-preview:open');
  const reveal = handlers.get('file-preview:reveal');

  // 场景 1：完全未指定会话（无 sessionId，或 sessionId 为空）
  const directResult = await read(event, { path: targetFile, watchKey: 'tab-direct' });
  assert.equal(directResult.ok, true, '无会话直接预览绝对路径应成功');
  assert.match(directResult.data.content, /class Standalone/);
  assert.equal(fetchCount, 0, '直接绝对路径不应发起任何 fetch');

  // 场景 2：会话未指定工作区（即使传入 sessionId，绝对路径也绝不查询后端工作区）
  const sessionResult = await read(event, { sessionId: '99999999', baseUrl: 'http://localhost:8088', path: targetFile, watchKey: 'tab-session' });
  assert.equal(sessionResult.ok, true, '未指定工作区的会话预览绝对路径应成功');
  assert.match(sessionResult.data.content, /class Standalone/);
  assert.equal(fetchCount, 0, '带 sessionId 的绝对路径同样不应发起后端请求');

  // 场景 3：外部编辑器打开与定位
  assert.equal((await open(event, { path: targetFile })).ok, true);
  assert.equal((await reveal(event, { path: targetFile })).ok, true);
  assert.equal(opened.length, 1);
  assert.equal(revealed.length, 1);
});

test('设计原型落盘接口仅放行工作区 .lingxi/design/*.html，拒绝越权路径与超限内容', async t => {
  const { root } = await fixture(t);

  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};
  const handlers = new Map();

  t.mock.method(global, 'fetch', async url => {
    const u = String(url);
    if (u.endsWith('/session/1')) {
      return new Response(JSON.stringify({ code: 1, data: { workspaceId: '2' } }), { status: 200 });
    }
    if (u.endsWith('/workspace/find/2')) {
      return new Response(JSON.stringify({ code: 1, data: { hostDir: root } }), { status: 200 });
    }
    return new Response('not found', { status: 404 });
  });

  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async () => '', showItemInFolder: () => {} },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);

  const event = { sender };
  const writeDesign = handlers.get('design-doc:write');
  const baseReq = { sessionId: '1', baseUrl: 'http://localhost:8088' };

  const okRes = await writeDesign(event, {
    ...baseReq,
    path: '.lingxi/design/landing-page.html',
    content: '<!DOCTYPE html><html><body><h1>Hi</h1></body></html>',
  });
  assert.equal(okRes.ok, true);
  const diskText = await fs.readFile(path.join(root, '.lingxi', 'design', 'landing-page.html'), 'utf8');
  assert.match(diskText, /<h1>Hi<\/h1>/);

  for (const badPath of ['index.html', '.lingxi/design/a.js', '.lingxi/design/../evil.html', '../evil.html', '.lingxi/design/sub/a.html']) {
    const badRes = await writeDesign(event, { ...baseReq, path: badPath, content: '<html></html>' });
    assert.equal(badRes.ok, false, `应拒绝非法路径: ${badPath}`);
  }

  const emptyRes = await writeDesign(event, { ...baseReq, path: '.lingxi/design/empty.html', content: '   ' });
  assert.equal(emptyRes.ok, false);

  const oversized = 'a'.repeat(MAX_BYTES + 1);
  const bigRes = await writeDesign(event, { ...baseReq, path: '.lingxi/design/big.html', content: oversized });
  assert.equal(bigRes.ok, false);
});

test('会话未绑定工作空间时设计原型落盘返回明确的工作目录提示，而非误报未建会话', async t => {
  freshCache();
  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};
  const handlers = new Map();

  t.mock.method(global, 'fetch', async url => {
    if (String(url).endsWith('/session/1')) {
      return new Response(JSON.stringify({ code: 1, data: { workspaceId: null } }), { status: 200 });
    }
    return new Response('not found', { status: 404 });
  });

  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async () => '', showItemInFolder: () => {} },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);

  const writeDesign = handlers.get('design-doc:write');
  const res = await writeDesign({ sender }, {
    sessionId: '1',
    baseUrl: 'http://localhost:8088',
    path: '.lingxi/design/landing-page.html',
    content: '<!DOCTYPE html><html><body><h1>Hi</h1></body></html>',
  });
  assert.equal(res.ok, false);
  assert.match(res.error, /工作目录|工作空间/);
  assert.doesNotMatch(res.error, /请先创建会话/);
});

test('workspaceId 支持按文件名过滤（空关键词不扫描），且 watch: false 不注册监听', async t => {
  const { root } = await fixture(t);
  await fs.mkdir(path.join(root, 'src'));
  await fs.writeFile(path.join(root, 'src', 'app.ts'), 'export const x = 1;');

  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};
  const handlers = new Map();

  t.mock.method(global, 'fetch', async url => {
    const u = String(url);
    if (u.includes('/session/')) {
      throw new Error('仅传 workspaceId 时不应查询 /session/');
    }
    if (u.endsWith('/workspace/find/7')) {
      return new Response(JSON.stringify({ code: 1, data: { hostDir: root } }), { status: 200 });
    }
    return new Response('not found', { status: 404 });
  });

  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async () => '', showItemInFolder: () => {} },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);

  const event = { sender };
  const search = handlers.get('file-preview:search');
  const read = handlers.get('file-preview:read');

  const empty = await search(event, {
    workspaceId: '7',
    baseUrl: 'http://localhost:8088',
    keyword: '   ',
  });
  assert.equal(empty.ok, true);
  assert.deepEqual(empty.data.results, []);

  const nameMatched = await search(event, {
    workspaceId: '7',
    baseUrl: 'http://localhost:8088',
    keyword: 'app',
  });
  assert.equal(nameMatched.ok, true);
  assert.deepEqual(nameMatched.data.results.map(r => r.path), ['src/app.ts']);

  const readNoWatch = await read(event, {
    workspaceId: '7',
    baseUrl: 'http://localhost:8088',
    path: 'sample.java',
    watchKey: 'mention',
    watch: false,
  });
  assert.equal(readNoWatch.ok, true);
  assert.equal(readNoWatch.data.watchId, undefined);
});

test('readWorkspaceAttachment：允许读取工作区内非空文件（含 Office 二进制），拒绝空文件、超 20MB 与越界路径', async t => {
  const { directory, root } = await fixture(t);
  const outside = path.join(directory, 'outside');
  await fs.mkdir(outside);
  await fs.writeFile(path.join(outside, 'secret.txt'), 'secret');

  await fs.writeFile(path.join(root, 'notes.md'), '# hello\n');
  const docxHeader = Buffer.concat([Buffer.from([0x50, 0x4b, 0x03, 0x04, 0x00, 0x00]), Buffer.alloc(1024, 0x41)]);
  await fs.writeFile(path.join(root, '报告.docx'), docxHeader);
  await fs.writeFile(path.join(root, 'empty.log'), Buffer.alloc(0));

  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};
  const handlers = new Map();

  t.mock.method(global, 'fetch', async url => {
    if (String(url).endsWith('/workspace/find/7')) {
      return new Response(JSON.stringify({ code: 1, data: { hostDir: root } }), { status: 200 });
    }
    return new Response('not found', { status: 404 });
  });

  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async () => '', showItemInFolder: () => {} },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);

  assert.equal(handlers.has('file-preview:read-mention'), false);
  const readAttachment = handlers.get('file-preview:read-attachment');
  const baseReq = { workspaceId: '7', baseUrl: 'http://localhost:8088' };

  const textRes = await readAttachment({ sender }, { ...baseReq, path: 'notes.md' });
  assert.equal(textRes.ok, true);
  assert.equal(textRes.data.name, 'notes.md');
  assert.equal(Buffer.from(textRes.data.bytes).toString('utf8'), '# hello\n');

  const docxRes = await readAttachment({ sender }, { ...baseReq, path: '报告.docx' });
  assert.equal(docxRes.ok, true);
  assert.equal(docxRes.data.name, '报告.docx');
  assert.equal(docxRes.data.bytes.length, docxHeader.length);

  const emptyRes = await readAttachment({ sender }, { ...baseReq, path: 'empty.log' });
  assert.equal(emptyRes.ok, false);
  assert.match(emptyRes.error, /为空/);

  const escapeRes = await readAttachment({ sender }, { ...baseReq, path: '../outside/secret.txt' });
  assert.equal(escapeRes.ok, false);
  assert.match(escapeRes.error, /工作目录/);
  assert.equal(MENTION_ATTACHMENT_MAX_BYTES, 20 * 1024 * 1024);
});

test('readWorkspaceImage 校验图片白名单、空文件、10MB 上限与工作区边界', async t => {
  const { directory, root } = await fixture(t);
  const outside = path.join(directory, 'outside');
  await fs.mkdir(outside);
  await fs.writeFile(path.join(outside, 'out.png'), Buffer.from([137, 80, 78, 71]));

  const pngBytes = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  await fs.writeFile(path.join(root, 'shot.png'), pngBytes);
  await fs.writeFile(path.join(root, 'bad.bmp'), Buffer.from([66, 77, 0, 0]));
  await fs.writeFile(path.join(root, 'empty.png'), Buffer.alloc(0));
  await fs.writeFile(path.join(root, 'oversize.jpg'), Buffer.alloc(MENTION_IMAGE_MAX_BYTES + 1));

  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};
  const handlers = new Map();

  t.mock.method(global, 'fetch', async url => {
    if (String(url).endsWith('/workspace/find/7')) {
      return new Response(JSON.stringify({ code: 1, data: { hostDir: root } }), { status: 200 });
    }
    return new Response('not found', { status: 404 });
  });

  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async () => '', showItemInFolder: () => {} },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
  });
  t.after(stop);

  const readImage = handlers.get('file-preview:read-image');
  const baseReq = { workspaceId: '7', baseUrl: 'http://localhost:8088' };

  const okRes = await readImage({ sender }, { ...baseReq, path: 'shot.png' });
  assert.equal(okRes.ok, true);
  assert.equal(okRes.data.name, 'shot.png');
  assert.equal(okRes.data.mime, 'image/png');
  assert.deepEqual(Buffer.from(okRes.data.bytes), pngBytes);

  const badExt = await readImage({ sender }, { ...baseReq, path: 'bad.bmp' });
  assert.equal(badExt.ok, false);
  assert.match(badExt.error, /格式/);

  const emptyRes = await readImage({ sender }, { ...baseReq, path: 'empty.png' });
  assert.equal(emptyRes.ok, false);
  assert.match(emptyRes.error, /为空/);

  const hugeRes = await readImage({ sender }, { ...baseReq, path: 'oversize.jpg' });
  assert.equal(hugeRes.ok, false);
  assert.match(hugeRes.error, /10 MB/);

  const escapeRes = await readImage({ sender }, { ...baseReq, path: '../outside/out.png' });
  assert.equal(escapeRes.ok, false);
  assert.match(escapeRes.error, /工作目录/);
});

test('工作区解析携带桌面 Bearer 凭证，401 时明确提示凭证失效而非服务不可用', async t => {
  const { root } = await fixture(t);
  const identity = await localIdentity();

  const authHeaders = [];
  t.mock.method(global, 'fetch', async (url, options) => {
    const auth = options?.headers?.Authorization;
    authHeaders.push({ url: String(url), auth });
    if (auth !== 'Bearer desktop-secret-123') {
      return { ok: false, status: 401, json: async () => ({ code: 401 }) };
    }
    return {
      ok: true,
      status: 200,
      json: async () => ({
        code: 1,
        data: String(url).endsWith('/remote/identity') ? identity
          : String(url).includes('/session/')
            ? { workspaceId: '7' }
            : { hostDir: root },
      }),
    };
  });

  const sender = new EventEmitter();
  sender.isDestroyed = () => false;
  sender.send = () => {};

  const handlers = new Map();
  let currentToken = 'desktop-secret-123';
  const stop = registerFilePreview({
    ipcMain: { handle: (channel, handler) => handlers.set(channel, handler) },
    shell: { openPath: async () => '', showItemInFolder: () => {} },
    getWindow: () => ({ isDestroyed: () => false, webContents: sender }),
    getAuthToken: () => currentToken,
  });
  t.after(stop);

  const readRes = await handlers.get('file-preview:read')(
    { sender },
    { sessionId: '101', baseUrl: 'http://localhost:8088', path: 'sample.java', watchKey: 'auth-tab', watch: false },
  );
  assert.equal(readRes.ok, true, '带有效 Bearer 时预览工作区相对路径必须成功');
  assert.match(readRes.data.content, /示例/);
  assert.deepEqual(authHeaders.map(entry => entry.auth), [
    'Bearer desktop-secret-123',
    'Bearer desktop-secret-123',
  ]);

  freshCache();
  const listRes = await handlers.get('file-preview:list-dir')(
    { sender },
    { sessionId: '101', baseUrl: 'http://localhost:8088', path: '' },
  );
  assert.equal(listRes.ok, true, '目录树查询也必须携带 Bearer');
  assert.equal(listRes.data.entries.length, 1);

  freshCache();
  currentToken = null;
  const unauthRes = await handlers.get('file-preview:read')(
    { sender },
    { sessionId: '101', baseUrl: 'http://localhost:8088', path: 'sample.java', watchKey: 'auth-tab', watch: false },
  );
  assert.equal(unauthRes.ok, false);
  assert.match(unauthRes.error, /凭证/, '401 必须明确提示凭证无效或未就绪，不能误报成服务不可用');
});

test('openSessionAttachment 清洗文件名并按扩展名安全分流默认打开与文件夹定位', async t => {
  const { directory } = await fixture(t);
  assert.equal(sanitizeAttachmentFileName('../../evil:name?.pdf', 'pdf'), 'evil_name_.pdf');
  assert.equal(sanitizeAttachmentFileName('', 'docx'), 'attachment.docx');

  const opened = [];
  const revealed = [];
  const fakeShell = {
    openPath: async file => { opened.push(file); return ''; },
    showItemInFolder: file => { revealed.push(file); },
  };
  const fakeFetch = async (url, options) => {
    assert.equal(options.headers.Authorization, 'Bearer tok-1');
    if (String(url).includes('00000000000000000000000000000000')) {
      return { ok: false, status: 404, arrayBuffer: async () => new ArrayBuffer(0) };
    }
    return { ok: true, status: 200, arrayBuffer: async () => Uint8Array.from([1, 2, 3]).buffer };
  };

  const pdfRes = await openSessionAttachment(
    {
      sessionId: '101',
      attachmentId: '580ed9a0837646eb9f6df4aaa317f8e4',
      name: 'dir/back.pdf',
      extension: 'pdf',
      baseUrl: 'http://localhost:8088',
    },
    () => 'tok-1',
    { shell: fakeShell, fetchImpl: fakeFetch, tempRoot: directory },
  );
  assert.equal(pdfRes.revealed, false);
  assert.equal(opened.length, 1);
  assert.ok(opened[0].endsWith('back.pdf'));

  // 只落盘不调起系统程序：右键的「在文件管理器中打开」与「预览」共用这一份临时副本
  const openedBefore = opened.length;
  const materialized = await materializeSessionAttachment(
    {
      sessionId: '101',
      attachmentId: '580ed9a0837646eb9f6df4aaa317f8e6',
      name: '合同.docx',
      extension: 'docx',
      baseUrl: 'http://localhost:8088',
    },
    () => 'tok-1',
    { shell: fakeShell, fetchImpl: fakeFetch, tempRoot: directory },
  );
  assert.ok(materialized.path.endsWith('合同.docx'), '落盘文件名必须是原始展示名清洗后的结果');
  assert.equal((await fs.readFile(materialized.path)).byteLength, 3, '返回路径必须指向真正写下的字节');
  assert.equal(opened.length, openedBefore, '只落盘时不得调起任何系统程序');

  const scriptRes = await openSessionAttachment(
    {
      sessionId: '101',
      attachmentId: '580ed9a0837646eb9f6df4aaa317f8e5',
      name: 'script.js',
      extension: 'js',
      baseUrl: 'http://localhost:8088',
    },
    () => 'tok-1',
    { shell: fakeShell, fetchImpl: fakeFetch, tempRoot: directory },
  );
  assert.equal(scriptRes.revealed, true, '脚本类扩展名不得直接 shell.openPath 执行');
  assert.equal(revealed.length, 1);

  await assert.rejects(
    openSessionAttachment(
      {
        sessionId: '101',
        attachmentId: '00000000000000000000000000000000',
        name: 'missing.pdf',
        baseUrl: 'http://localhost:8088',
      },
      () => 'tok-1',
      { shell: fakeShell, fetchImpl: fakeFetch, tempRoot: directory },
    ),
    /不存在/,
  );
});

