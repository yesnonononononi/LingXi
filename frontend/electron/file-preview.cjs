const fs = require('node:fs');
const fsp = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { isLocalBackend } = require('./host-identity.cjs');

const MAX_BYTES = 256 * 1024;
const MAX_LINES = 3000;
/**
 * 与后端 `UploadRules.DOCUMENT_MAX_BYTES` 同值（20MB）：这是主进程在把文件读进内存前的早拦，
 * 权威判据仍是后端的字节校验。两处改动必须同时改，前端不额外放宽。
 */
const MENTION_ATTACHMENT_MAX_BYTES = 20 * 1024 * 1024;
const MENTION_IMAGE_MAX_BYTES = 10 * 1024 * 1024;
const MENTION_IMAGE_MIME_BY_EXT = {
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.gif': 'image/gif',
};

/**
 * 预览框可渲染的图片扩展名 → MIME。
 *
 * <p>只登记 Chromium 自己解得出的格式：多收一种解不了的扩展名，用户看到的是「点开一片空白」，
 * 比明说不支持更糟，所以 tiff / heic 不在表内。</p>
 *
 * <p>与 {@link MENTION_IMAGE_MIME_BY_EXT} 刻意不合并：那一份是「随消息发送」的口径，要穿过后端
 * {@code ImageUploadRules}（只收 png/jpeg/webp/gif），格式比预览窄是硬约束，不是漏改。</p>
 */
const PREVIEW_IMAGE_MIME_BY_EXT = {
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.jfif': 'image/jpeg',
  '.webp': 'image/webp',
  '.gif': 'image/gif',
  '.bmp': 'image/bmp',
  '.ico': 'image/x-icon',
  '.svg': 'image/svg+xml',
  '.avif': 'image/avif',
  '.apng': 'image/apng',
};

/** 图片预览体积上限：只在本机渲染，比随消息发送宽；一次 IPC 传整块字节，再大就不值得了。 */
const PREVIEW_IMAGE_MAX_BYTES = 16 * 1024 * 1024;

/**
 * 「用系统默认程序打开」允许的扩展名。
 *
 * <p>Windows 会把部分脚本当程序执行，所以这里只放行文本与图片；其余一律走「定位」让用户自己选编辑器。</p>
 */
const OPEN_SAFE_EXTENSIONS = new Set([
  '.txt', '.md', '.java', '.json', '.yaml', '.yml', '.xml', '.vue', '.ts', '.tsx', '.css', '.scss',
  '.sql', '.csv', '.log', '.properties', '.kt', '.go', '.rs', '.c', '.h', '.cpp',
  ...Object.keys(PREVIEW_IMAGE_MIME_BY_EXT),
]);

/**
 * 会话文件附件「点击直接用系统默认程序打开」白名单：在工作区安全文本/图片之外，
 * 额外放行 PDF / Office / 网页与配置文件；可执行或脚本扩展名仍降级到文件管理器定位，避免误触发执行。
 */
const ATTACHMENT_OPEN_SAFE_EXTENSIONS = new Set([
  ...OPEN_SAFE_EXTENSIONS,
  '.pdf', '.docx', '.pptx', '.xlsx', '.html', '.htm', '.ini', '.toml', '.conf', '.gradle',
]);

const ATTACHMENT_ID_PATTERN = /^[0-9a-f]{32}$/;
const ATTACHMENT_TEMP_DIR_NAME = 'lingxi-session-attachments';

/**
 * 清洗会话附件的临时文件名：去掉路径段与 Windows 非法字符，保留原始扩展名并截断长度。
 */
function sanitizeAttachmentFileName(rawName, fallbackExtension = '') {
  const baseName = String(rawName ?? '')
    .split(/[\\/]/)
    .filter(Boolean)
    .pop() ?? '';
  const cleaned = baseName
    .replace(/[<>:"/\\|?*\x00-\x1f]/g, '_')
    .trim();
  const safeBase = !cleaned || cleaned === '.' || cleaned === '..' ? 'attachment' : cleaned;
  const normalizedFallbackExt = fallbackExtension
    ? (String(fallbackExtension).startsWith('.') ? String(fallbackExtension) : `.${fallbackExtension}`)
      .replace(/[^A-Za-z0-9.]/g, '')
      .toLowerCase()
    : '';
  const ext = path.extname(safeBase).toLowerCase() || normalizedFallbackExt;
  const rawStem = ext && safeBase.toLowerCase().endsWith(ext)
    ? safeBase.slice(0, safeBase.length - ext.length)
    : safeBase;
  const trimmedStem = (rawStem.replace(/[. ]+$/g, '') || 'attachment').slice(0, 100);
  return `${trimmedStem}${ext}`;
}

/**
 * 拉取会话附件字节落到本机临时目录，返回落盘后的绝对路径与（清洗过的）文件名。
 *
 * <p>为什么必须有这一步：附件元数据里没有绝对路径 —— 后端只暴露字节，原件名与内容都在它的数据目录里
 * （见 {@code SessionAttachmentStore} 的接口契约：前端绝不持有真实磁盘路径）。于是临时副本是渲染层
 * 唯一能拿到的本机文件，「用默认程序打开」「在文件管理器中打开」与右侧预览框都从这一份走。
 * 文件名沿用原始展示名，所以文件管理器里看到的是用户上传时认识的那个名字。</p>
 *
 * <p>凭证由调用方按 base 现取（{@code getAuthToken(base)}）：同一台桌面端可能同时连着多台后端，
 * 每台的凭证互不通用。</p>
 */
async function materializeSessionAttachment(request, getAuthToken = null, deps = {}) {
  const base = await resolveLocalBase(request?.baseUrl);
  const sessionId = resolveId(request?.sessionId);
  const attachmentId = String(request?.attachmentId ?? '').trim().toLowerCase();
  if (!ATTACHMENT_ID_PATTERN.test(attachmentId)) {
    throw new Error('附件标识不正确');
  }
  const fetchImpl = deps.fetchImpl ?? fetch;
  const tempRoot = deps.tempRoot || os.tmpdir();

  const token = typeof getAuthToken === 'function' ? await getAuthToken(base) : null;
  const headers = token ? { Authorization: `Bearer ${token}` } : undefined;
  const response = await fetchImpl(`${base}/session/${sessionId}/attachments/${attachmentId}`, {
    signal: AbortSignal.timeout(15000),
    redirect: 'error',
    ...(headers ? { headers } : {}),
  });
  if (response.status === 401) throw new Error('本地访问凭证无效或未就绪，请重试或重启应用');
  if (response.status === 404) throw new Error('附件不存在或已被清理');
  if (!response.ok) throw new Error('读取会话附件失败，请检查本地服务');

  const arrayBuffer = await response.arrayBuffer();
  const data = Buffer.from(arrayBuffer);
  const safeName = sanitizeAttachmentFileName(request?.name, request?.extension);
  const targetDir = path.join(tempRoot, ATTACHMENT_TEMP_DIR_NAME, sessionId, attachmentId);
  await fsp.mkdir(targetDir, { recursive: true });
  const targetPath = path.join(targetDir, safeName);
  const tempPath = `${targetPath}.${randomUUID()}.tmp`;
  try {
    await fsp.writeFile(tempPath, data);
    await fsp.rename(tempPath, targetPath);
  } catch (error) {
    await fsp.rm(tempPath, { force: true }).catch(() => {});
    throw error;
  }
  return { path: targetPath, name: safeName };
}

/**
 * 拉取会话附件字节落到本机临时目录，并交给系统默认程序打开（高危脚本扩展名降级到目录定位）。
 */
async function openSessionAttachment(request, getAuthToken = null, deps = {}) {
  const shellImpl = deps.shell;
  if (!shellImpl || typeof shellImpl.openPath !== 'function' || typeof shellImpl.showItemInFolder !== 'function') {
    throw new Error('系统打开能力不可用');
  }
  const { path: targetPath, name: safeName } = await materializeSessionAttachment(request, getAuthToken, deps);

  const ext = path.extname(safeName).toLowerCase();
  if (ATTACHMENT_OPEN_SAFE_EXTENSIONS.has(ext)) {
    const openError = await shellImpl.openPath(targetPath);
    if (openError) throw new Error('没有可用的默认程序打开该文件');
    return { revealed: false, path: targetPath };
  }
  shellImpl.showItemInFolder(targetPath);
  return { revealed: true, path: targetPath };
}

/** 会话工作目录缓存时长：展开十个目录要打二十次后端，而这个映射在会话存续期间基本不变。 */
const WORKSPACE_ROOT_TTL_MS = 30 * 1000;
/** 缓存条数上限：长期运行不能只进不出。 */
const MAX_WORKSPACE_ROOT_ENTRIES = 200;
/** 搜索时间预算：到点先回已找到的，别让罕见关键词把整棵树走完再干等十几秒。 */
const SEARCH_BUDGET_MS = 400;

/** key = base|sessionId → {root, base, sessionId, at}。 */
const workspaceRoots = new Map();

/** 清空工作目录缓存（测试隔离与会话切换用）。 */
function clearWorkspaceRootCache() {
  workspaceRoots.clear();
}

/**
 * 校验这个后端确实运行在本机。
 *
 * <p>预览、目录树、@ 引用都直接读宿主磁盘：后端在另一台机器时，读到的就不是它看到的那些文件。
 * 判据是两端机器标识相等（{@link isLocalBackend}），不是地址回环 —— 隧道把远端后端映射到
 * localhost 时，回环判据会把预览指向客户端磁盘。</p>
 */
async function resolveLocalBase(value) {
  const url = new URL(value || 'http://localhost:8088');
  if (!['http:', 'https:'].includes(url.protocol)
      || url.username || url.password || url.search || url.hash || url.pathname !== '/') {
    throw new Error('无法识别的后端地址');
  }
  if (!(await isLocalBackend(url.origin))) {
    // 两种可能都置在这里：真不在这台机器上，或者后端版本过旧没报 hostId（此时也无从证明同机）。
    throw new Error('后端不在这台机器上（或版本过旧未提供机器标识），无法直接预览本地文件');
  }
  return url.origin;
}

async function fetchData(base, endpoint, getAuthToken = null) {
  const token = typeof getAuthToken === 'function' ? await getAuthToken(base) : null;
  const headers = token ? { Authorization: `Bearer ${token}` } : undefined;
  const response = await fetch(base + endpoint, {
    signal: AbortSignal.timeout(5000),
    redirect: 'error',
    ...(headers ? { headers } : {}),
  });
  if (response.status === 401) throw new Error('本地访问凭证无效或未就绪，请重试或重启应用');
  if (!response.ok) throw new Error('无法读取会话工作空间，请检查本地服务');
  const result = await response.json();
  if (result.code !== 1 || !result.data) throw new Error('会话或工作空间不存在');
  return result.data;
}

function resolveId(value) {
  if (typeof value === 'number' && !Number.isSafeInteger(value)) throw new Error('会话标识不正确');
  const id = String(value ?? '');
  if (!/^\d+$/.test(id)) throw new Error('请先创建会话后再预览文件');
  return id;
}

function resolveWorkspaceId(value) {
  if (typeof value === 'number' && !Number.isSafeInteger(value)) throw new Error('工作空间标识不正确');
  const id = String(value ?? '');
  if (!/^\d+$/.test(id)) throw new Error('当前会话未绑定本地工作目录，请先选择项目工作空间');
  return id;
}

async function resolveWorkspaceFile(request, getAuthToken) {
  const requestedPath = request?.path;
  if (typeof requestedPath !== 'string' || !requestedPath.trim() || requestedPath.includes('\0')) {
    throw new Error('文件路径不能为空');
  }
  // 绝对路径整机只读放行：直接校验物理文件存在性，不依赖会话、工作区与本地后端服务。
  // 未指定工作区的会话、临时会话或外部绝对路径均可直接读盘。
  if (path.isAbsolute(requestedPath)) {
    const filePath = await resolveAbsoluteFile(requestedPath);
    return { filePath, sessionId: request?.sessionId ? String(request.sessionId) : '', base: '' };
  }
  const { root, base, sessionId } = await resolveWorkspaceRoot(request, getAuthToken);
  const filePath = await resolvePreviewFile(root, requestedPath);
  return { filePath, sessionId, base };
}

async function resolveWorkspaceRoot(request, getAuthToken) {
  const base = await resolveLocalBase(request?.baseUrl);
  const rawSessionId = request?.sessionId != null ? String(request.sessionId).trim() : '';
  const rawWorkspaceId = request?.workspaceId != null ? String(request.workspaceId).trim() : '';
  if (!rawSessionId && rawWorkspaceId !== '') {
    const workspaceId = resolveWorkspaceId(request.workspaceId);
    const key = base + '|ws:' + workspaceId;
    const cached = workspaceRoots.get(key);
    if (cached && Date.now() - cached.at < WORKSPACE_ROOT_TTL_MS) {
      return { root: cached.root, base, sessionId: '', workspaceId };
    }
    const workspace = await fetchData(base, '/workspace/find/' + workspaceId, getAuthToken);
    if (!workspace.hostDir) throw new Error('会话没有可用的本地工作目录');
    rememberWorkspaceRoot(key, { root: workspace.hostDir, base, sessionId: '', workspaceId });
    return { root: workspace.hostDir, base, sessionId: '', workspaceId };
  }
  const sessionId = resolveId(request?.sessionId);
  const key = base + '|' + sessionId;
  const cached = workspaceRoots.get(key);
  if (cached && Date.now() - cached.at < WORKSPACE_ROOT_TTL_MS) {
    return { root: cached.root, base, sessionId, workspaceId: '' };
  }
  // 不按执行环境（local / sandbox）分流：沙箱工作空间的 workDir 就是宿主目录，
  // 预览由主进程用宿主权限直接读盘，沙箱只约束 agent 的子进程。
  // 真正的前置条件是「这个工作空间有宿主目录」。
  // 注意：预览内容只回给渲染进程，不进模型上下文，agent 不会因此「同步收到」。
  const session = await fetchData(base, '/session/' + sessionId, getAuthToken);
  const workspaceId = resolveWorkspaceId(session.workspaceId);
  const workspace = await fetchData(base, '/workspace/find/' + workspaceId, getAuthToken);
  if (!workspace.hostDir) throw new Error('会话没有可用的本地工作目录');
  rememberWorkspaceRoot(key, { root: workspace.hostDir, base, sessionId, workspaceId });
  return { root: workspace.hostDir, base, sessionId, workspaceId };
}

/** 写入缓存并守住条数上限：先清过期项，仍超量就按插入顺序丢最老的。 */
function rememberWorkspaceRoot(key, entry) {
  workspaceRoots.set(key, {...entry, at: Date.now()});
  if (workspaceRoots.size <= MAX_WORKSPACE_ROOT_ENTRIES) return;
  const now = Date.now();
  for (const [cachedKey, value] of workspaceRoots) {
    if (now - value.at >= WORKSPACE_ROOT_TTL_MS) workspaceRoots.delete(cachedKey);
  }
  while (workspaceRoots.size > MAX_WORKSPACE_ROOT_ENTRIES) {
    workspaceRoots.delete(workspaceRoots.keys().next().value);
  }
}

/**
 * 设计原型落盘：只允许写工作区内 `.lingxi/design/` 下的 html 文件。
 *
 * <p>预览器整体是只读的，这里是唯一的写口，所以白名单收得很窄：相对路径、固定目录、固定扩展名，
 * 并在建目录后再按真实路径复核一次，防止目录联接把写入带出工作区。</p>
 */
async function writeDesignDocument(request, getAuthToken) {
  const requestedPath = request?.path;
  const content = request?.content;
  if (typeof requestedPath !== 'string' || !DESIGN_PATH_PATTERN.test(requestedPath.replace(/\\/g, '/'))) {
    throw new Error('设计原型只能保存到 .lingxi/design/ 下的 .html 文件');
  }
  if (typeof content !== 'string' || !content.trim()) throw new Error('设计原型内容不能为空');
  if (Buffer.byteLength(content, 'utf8') > MAX_BYTES) throw new Error('设计原型超过 256 KB，无法保存');
  const { root } = await resolveWorkspaceRoot(request, getAuthToken);
  const realRoot = await fsp.realpath(root);
  const target = path.resolve(realRoot, requestedPath);
  await fsp.mkdir(path.dirname(target), { recursive: true });
  const realDir = await fsp.realpath(path.dirname(target));
  const relative = path.relative(realRoot, realDir);
  if (!relative || relative.startsWith('..') || path.isAbsolute(relative)) {
    throw new Error('设计原型目录实际位置不在当前会话工作目录内');
  }
  const filePath = path.join(realDir, path.basename(target));
  const tmpPath = filePath + '.' + randomUUID() + '.tmp';
  await fsp.writeFile(tmpPath, content, 'utf8');
  await fsp.rename(tmpPath, filePath);
  return { path: filePath, size: Buffer.byteLength(content, 'utf8') };
}

const DESIGN_PATH_PATTERN = /^\.lingxi\/design\/[\w\u4e00-\u9fa5.-]+\.html$/;

/**
 * 解析待预览文件：绝对路径整机放行，相对路径锚定工作区。
 *
 * <p>相对路径没有锚点就无从解析（模型给的 target 多是 `src/main/App.java` 这类），所以它必须落在
 * 工作区内；绝对路径则是用户或模型明确点名的位置，整机只读放行。这是「预览器可读整机代码」的口径：
 * 放开的是绝对路径，不是相对路径的默认锚点。</p>
 */
async function resolvePreviewFile(root, requestedPath) {
  if (typeof requestedPath !== 'string' || !requestedPath.trim() || requestedPath.includes('\0')) {
    throw new Error('文件路径不能为空');
  }
  if (path.isAbsolute(requestedPath)) return resolveAbsoluteFile(requestedPath);
  return resolveContainedFile(root, requestedPath);
}

/** 绝对路径：只要求它确实是一个存在的文件，不对所在目录设限。 */
async function resolveAbsoluteFile(requestedPath) {
  const realFile = await fsp.realpath(requestedPath);
  const stat = await fsp.stat(realFile);
  if (!stat.isFile()) throw new Error('所选路径不是文件');
  return realFile;
}

async function resolveContainedFile(root, requestedPath) {
  if (typeof requestedPath !== 'string' || !requestedPath.trim() || requestedPath.includes('\0')) {
    throw new Error('文件路径不能为空');
  }
  const realRoot = await fsp.realpath(root);
  const candidate = path.resolve(realRoot, requestedPath);
  const relative = path.relative(realRoot, candidate);
  if (!relative || relative === '..' || relative.startsWith('..' + path.sep) || path.isAbsolute(relative)
      || (process.platform === 'win32' && relative.includes(':'))) {
    throw new Error('只能预览当前会话工作目录内的文件');
  }
  // 检查最终真实路径，防止符号链接或目录联接越过工作空间边界。
  const realFile = await fsp.realpath(candidate);
  const realRelative = path.relative(realRoot, realFile);
  if (!realRelative || realRelative === '..' || realRelative.startsWith('..' + path.sep) || path.isAbsolute(realRelative)) {
    throw new Error('文件实际位置不在当前会话工作目录内');
  }
  return realFile;
}

/**
 * 二进制判据：NUL 与 C0 控制符。
 *
 * <p>ESC(0x1B) 刻意不在禁集里：构建日志、彩色终端输出靠它着色，`npm run build > build.log`
 * 这类文件带成百上千个，把它们判成二进制等于让所有日志都附带不进来、预览打不开。
 * 真正的二进制有 NUL 和各路控件垫底，去掉一个 ESC 不会漏判。</p>
 */
const BINARY_CONTROL_PATTERN = /[\x00-\x08\x0e-\x1a\x1c-\x1f]/;

/**
 * 终端控制序列（CSI 彩色 / OSC 标题 / 单字符 ESC 序列），只用于剥色。
 *
 * <p>剥掉的理由不是洁癖：留着 {@code \x1b[36m} 会作为普通字符进模型上下文白烧 token，
 * 而且 `[36m` 会散落在代码中间，读起来比原文更糊。</p>
 */
const ANSI_ESCAPE_PATTERN = /\x1b(?:\[[0-?]*[ -/]*[@-~]|\][\s\S]*?(?:\x07|\x1b\\)|[@-_])/g;

function decodeTextBuffer(bytes, { stream = false, binaryMessage = '二进制文件无法按代码预览，请在文件夹中查看' } = {}) {
  let encoding = 'UTF-8';
  let content;
  if (bytes[0] === 0xff && bytes[1] === 0xfe) {
    encoding = 'UTF-16LE';
  } else if (bytes[0] === 0xfe && bytes[1] === 0xff) {
    encoding = 'UTF-16BE';
  }
  try {
    content = new TextDecoder(encoding, { fatal: true }).decode(bytes, { stream });
  } catch {
    encoding = 'GB18030';
    try {
      content = new TextDecoder('gb18030', { fatal: true }).decode(bytes, { stream });
    } catch {
      throw new Error('文件编码无法识别或不是文本文件，请在文件夹中查看');
    }
  }
  // 先剥终端控制序列再判二进制：彩色日志剥完就是正常文本，剩下不可解释的控件才算二进制。
  const text = content.replace(ANSI_ESCAPE_PATTERN, '');
  if (BINARY_CONTROL_PATTERN.test(text)) throw new Error(binaryMessage);
  return { content: text.replace(/\r\n?/g, '\n'), encoding };
}

async function readTextPreview(filePath) {
  const file = await fsp.open(filePath, 'r');
  try {
    const stat = await file.stat();
    if (!stat.isFile()) throw new Error('所选路径不是文件');
    const buffer = Buffer.alloc(Math.min(stat.size, MAX_BYTES));
    const { bytesRead } = await file.read(buffer, 0, buffer.length, 0);
    const bytes = buffer.subarray(0, bytesRead);
    const decoded = decodeTextBuffer(bytes, { stream: stat.size > bytesRead });
    let content = decoded.content;
    const lines = content.split('\n');
    const truncated = stat.size > bytesRead || lines.length > MAX_LINES;
    if (lines.length > MAX_LINES) content = lines.slice(0, MAX_LINES).join('\n');
    return { kind: 'text', path: filePath, content, encoding: decoded.encoding, size: stat.size, truncated };
  } finally {
    await file.close();
  }
}

/** 命中预览图片白名单就返回 MIME，否则 null —— 「这份文件按图片读」的唯一判据。 */
function imageMimeForPreview(filePath) {
  return PREVIEW_IMAGE_MIME_BY_EXT[path.extname(String(filePath)).toLowerCase()] || null;
}

/**
 * 读取图片供预览框渲染。
 *
 * <p>返回原始字节而不是 base64：渲染进程转成 blob URL 交给 {@code <img>}，图片既不进模型上下文，
 * 也不占 DOM 文本；用完由渲染侧 revoke，不留常驻 URL 面。</p>
 */
async function readImagePreview(filePath, mime) {
  const stat = await fsp.stat(filePath);
  if (!stat.isFile()) throw new Error('所选路径不是文件');
  if (stat.size === 0) throw new Error('图片文件为空，无法预览');
  if (stat.size > PREVIEW_IMAGE_MAX_BYTES) throw new Error('图片超过 16 MB，无法在预览框中打开');
  const buffer = await fsp.readFile(filePath);
  return {
    kind: 'image',
    path: filePath,
    mime,
    size: stat.size,
    bytes: new Uint8Array(buffer.buffer, buffer.byteOffset, buffer.byteLength),
  };
}

/** 二进制嗅探只看开头这一段：与后端 `ReadFileToolExecutor#isBinary` 同口径（NUL 即二进制），不为判定扫全文件。 */
const BINARY_SNIFF_BYTES = 8 * 1024;

/**
 * 读取工作区文档/文本附件字节用于上传：仅校验常规文件、非空与 20 MB 单文件上限。
 *
 * <p>主进程不做二进制拒绝或文本解码，格式白名单与提取全部交由后端 {@code UploadRules} 统一裁决。</p>
 */
async function readWorkspaceAttachment(request, getAuthToken) {
  const { filePath } = await resolveWorkspaceFile(request, getAuthToken);
  const stat = await fsp.stat(filePath);
  if (!stat.isFile()) throw new Error('所选路径不是文件');
  if (stat.size === 0) throw new Error('文件为空（0 字节），没有可附带的内容');
  if (stat.size > MENTION_ATTACHMENT_MAX_BYTES) throw new Error('文档附件超过 20 MB 上限，无法附带发送');
  const buffer = await fsp.readFile(filePath);
  return {
    path: filePath,
    name: path.basename(filePath),
    size: stat.size,
    bytes: new Uint8Array(buffer.buffer, buffer.byteOffset, buffer.byteLength),
  };
}

/**
 * 读取工作区图片文件用于随消息发送：校验受限扩展名与 10 MB 单文件上限。
 */
async function readWorkspaceImage(request, getAuthToken) {
  const { filePath } = await resolveWorkspaceFile(request, getAuthToken);
  const ext = path.extname(filePath).toLowerCase();
  const mime = MENTION_IMAGE_MIME_BY_EXT[ext];
  if (!mime) throw new Error('暂不支持的图片格式，仅支持 PNG、JPG、WEBP、GIF');
  const stat = await fsp.stat(filePath);
  if (!stat.isFile()) throw new Error('所选路径不是文件');
  if (stat.size === 0) throw new Error('图片文件为空，无法附带发送');
  if (stat.size > MENTION_IMAGE_MAX_BYTES) throw new Error('图片超过 10 MB 上限，无法附带发送');
  const buffer = await fsp.readFile(filePath);
  return {
    path: filePath,
    name: path.basename(filePath),
    mime,
    size: stat.size,
    bytes: new Uint8Array(buffer.buffer, buffer.byteOffset, buffer.byteLength),
  };
}

/* ============================ 工作区目录树 ============================ */

/**
 * 目录树默认忽略的名字。
 *
 * <p>这些目录进去就是几万条，树和搜索都会被撑废；用户真要翻它们，用系统文件管理器更合适。
 * `.lingxi` 刻意不忽略：计划书、设计原型都在里面，是这棵树最该能点开的地方。</p>
 */
const IGNORED_NAMES = new Set([
  'node_modules', '.git', '.svn', '.hg', 'dist', 'dist-check', 'target', 'build', 'out', 'coverage',
  '.idea', '.vscode', '.run', 'logs', '__pycache__', '.gradle', '.cache', '.pytest_cache',
  '.DS_Store', 'Thumbs.db'
]);
/** 单个目录一次返回的条数：首屏只回这么多，其余靠「显示更多」按需翻页。 */
const DIR_PAGE_SIZE = 200;
/** 单个目录可浏览的总条数上限：再大的目录在面板里也没法用，封顶并告知。 */
const MAX_DIR_ENTRIES = 2000;
/** 搜索结果上限。 */
const MAX_SEARCH_RESULTS = 200;
/** 搜索递归深度上限：防止深目录（如嵌套依赖）把 IPC 拖死。 */
const MAX_SEARCH_DEPTH = 12;

/** 分页偏移：外部输入，非负整数以外一律按 0 处理（翻页只影响展示范围，不必报错打断）。 */
function resolveOffset(value) {
  return Number.isInteger(value) && value > 0 ? value : 0;
}

/** 路径统一成正斜杠相对工作区根，前端再原样交回来。 */
function toWorkspaceRelative(rootDir, targetPath) {
  const relative = path.relative(rootDir, targetPath);
  return relative.split(path.sep).join('/');
}

/**
 * 把请求里的相对路径解析成工作区内的真实目录。
 *
 * <p>与 {@link resolveContainedFile} 同一套包含性口径，只是允许目录；空串表示工作区根。
 * 符号链接一律不跟随（`readdir` 的 dirent 就不报目录），否则目录联接能把树带出工作区。</p>
 */
async function resolveWorkspaceDirectory(realRoot, requestedPath) {
  const relativePath = typeof requestedPath === 'string' ? requestedPath.trim() : '';
  if (relativePath.includes('\0')) throw new Error('目录路径不能为空');
  if (path.isAbsolute(relativePath)) throw new Error('目录树只能浏览当前工作区内的目录');
  const candidate = relativePath ? path.resolve(realRoot, relativePath) : realRoot;
  const relative = path.relative(realRoot, candidate);
  if (relative === '..' || relative.startsWith('..' + path.sep) || path.isAbsolute(relative)
      || (process.platform === 'win32' && relative.includes(':'))) {
    throw new Error('目录树只能浏览当前工作区内的目录');
  }
  const stat = await fsp.stat(candidate);
  if (!stat.isDirectory()) throw new Error('所选路径不是目录');
  return candidate;
}

/**
 * 目录条目的分页切片：`entries` 已排序，返回本页与剩余信息。
 *
 * <p>单独抽出来是为了能直接单测边界（最后一页不足一页、offset 越界、超出可浏览上限），
 * 不必为了跑一次分页去起 Electron 和后端。</p>
 */
function paginateDirectory(entries, offset) {
  const total = Math.min(entries.length, MAX_DIR_ENTRIES);
  const page = entries.slice(offset, Math.min(offset + DIR_PAGE_SIZE, total));
  return {entries: page, total, hasMore: offset + page.length < total};
}

/**
 * 列出工作区内一个目录的直接子项；只有目录与普通文件，符号链接跳过。
 *
 * <p>分页返回：目录可能有几千条，一次全塞给渲染进程会让树生成几千行 DOM。
 * 每页 {@link DIR_PAGE_SIZE} 条，前端点「显示更多」再取下一页；{@link MAX_DIR_ENTRIES}
 * 是绝对上限，超过时靠 {@code capped} 告诉界面「还有更多但不再列了」。</p>
 */
async function listWorkspaceDirectory(request, getAuthToken) {
  const { root } = await resolveWorkspaceRoot(request, getAuthToken);
  const realRoot = await fsp.realpath(root);
  const dirPath = await resolveWorkspaceDirectory(realRoot, request?.path);
  const dirents = await fsp.readdir(dirPath, { withFileTypes: true });
  const entries = [];
  for (const dirent of dirents) {
    if (IGNORED_NAMES.has(dirent.name)) continue;
    const isDir = dirent.isDirectory();
    if (!isDir && !dirent.isFile()) continue;
    entries.push({
      name: dirent.name,
      path: toWorkspaceRelative(realRoot, path.join(dirPath, dirent.name)),
      dir: isDir
    });
  }
  // 目录在前、同类按名字排：树里最烦的就是文件混在目录中间。
  entries.sort((left, right) => (left.dir === right.dir
    ? left.name.localeCompare(right.name, 'zh-Hans-CN')
    : (left.dir ? -1 : 1)));
  const page = paginateDirectory(entries, resolveOffset(request?.offset));
  return {
    path: toWorkspaceRelative(realRoot, dirPath),
    entries: page.entries,
    total: page.total,
    hasMore: page.hasMore,
    capped: entries.length > MAX_DIR_ENTRIES
  };
}

/**
 * 按名字在工作区内递归找文件。
 *
 * <p>筛选框必须能命中还没展开的深层文件，所以走一次真正的目录遍历而不是过滤已加载节点；
 * 遍历范围仍然只有工作区，忽略规则与目录树一致。</p>
 *
 * <p>两条刹车：**时间预算**（{@link SEARCH_BUDGET_MS} 到点先回已找到的，罕见关键词不必等十几秒）
 * 和**取代**（同一会话来了新的一次搜索，旧的遍历在下个目录就退出，省得连打关键词时几个全量扫描赛跑）。</p>
 */
async function searchWorkspaceFiles(request, getAuthToken) {
  const keyword = String(request?.keyword ?? '').trim().toLowerCase();
  if (!keyword) return { results: [], truncated: false, partial: false };
  const { root, base, sessionId, workspaceId } = await resolveWorkspaceRoot(request, getAuthToken);
  const realRoot = await fsp.realpath(root);
  const scopeId = workspaceId ? `ws:${workspaceId}` : sessionId;
  const token = beginSearch(base, scopeId);
  return walkWorkspace(realRoot, keyword, {
    budgetMs: SEARCH_BUDGET_MS,
    isStale: () => token !== searchTokens.get(base + '|' + scopeId)
  });
}

/** base|sessionId → 当前这次搜索的令牌；新搜索自增即让旧遍历作废。 */
const searchTokens = new Map();

function beginSearch(base, sessionId) {
  const key = base + '|' + sessionId;
  const token = (searchTokens.get(key) ?? 0) + 1;
  searchTokens.set(key, token);
  return token;
}

/**
 * 遍历工作区找匹配文件。
 *
 * <p>`isStale` / `budgetMs` 注入进来是为了能直接单测：真起一次 42k 目录的搜索没法当用例跑。</p>
 */
async function walkWorkspace(realRoot, keyword, { budgetMs, isStale }) {
  const deadline = Date.now() + budgetMs;
  const results = [];
  const queue = [''];
  let index = 0;
  while (index < queue.length) {
    if (isStale()) return { results, truncated: false, partial: false };
    if (Date.now() > deadline) {
      results.sort((left, right) => left.path.localeCompare(right.path, 'zh-Hans-CN'));
      return { results, truncated: false, partial: true };
    }
    const relativeDir = queue[index];
    index += 1;
    let dirents;
    try {
      dirents = await fsp.readdir(relativeDir ? path.join(realRoot, relativeDir) : realRoot, { withFileTypes: true });
    } catch {
      continue;
    }
    for (const dirent of dirents) {
      if (IGNORED_NAMES.has(dirent.name)) continue;
      const childRelative = relativeDir ? `${relativeDir}/${dirent.name}` : dirent.name;
      if (dirent.isDirectory()) {
        if (childRelative.split('/').length < MAX_SEARCH_DEPTH) queue.push(childRelative);
        continue;
      }
      if (!dirent.isFile() || !dirent.name.toLowerCase().includes(keyword)) continue;
      results.push({ name: dirent.name, path: childRelative, dir: false });
      if (results.length >= MAX_SEARCH_RESULTS) return { results, truncated: true, partial: false };
    }
  }
  results.sort((left, right) => left.path.localeCompare(right.path, 'zh-Hans-CN'));
  return { results, truncated: false, partial: false };
}

function registerFilePreview({ ipcMain, shell, getWindow, getAuthToken }) {
  const watches = new Map();
  const watchedSenders = new WeakSet();
  const assertSender = event => {
    const window = getWindow();
    if (!window || window.isDestroyed() || event.sender !== window.webContents) throw new Error('文件操作窗口不可用');
    if (event.senderFrame && event.senderFrame !== window.webContents.mainFrame) throw new Error('文件操作只能从主窗口发起');
  };
  const closeWatch = id => {
    const entry = watches.get(id);
    if (!entry) return;
    clearTimeout(entry.timer);
    entry.watcher.close();
    watches.delete(id);
  };
  const run = handler => async (event, request) => {
    try {
      assertSender(event);
      return { ok: true, data: await handler(event, request) };
    } catch (error) {
      const message = error.code === 'ENOENT' ? '文件不存在或已被删除'
        : error.code === 'EACCES' || error.code === 'EPERM' ? '没有权限读取该文件'
          : error.code ? '无法操作该文件，请检查文件状态'
            : error instanceof TypeError || ['AbortError', 'TimeoutError'].includes(error.name) ? '无法连接本地服务，请检查服务状态' : error.message;
      return { ok: false, error: message || '文件操作失败，请重试' };
    }
  };
  ipcMain.handle('file-preview:read', run(async (event, request) => {
    const resolved = await resolveWorkspaceFile(request, getAuthToken);
    const imageMime = imageMimeForPreview(resolved.filePath);
    const data = imageMime
      ? await readImagePreview(resolved.filePath, imageMime)
      : await readTextPreview(resolved.filePath);
    if (request?.watch === false) return data;
    const key = (resolved.base ? resolved.base + '/' + resolved.sessionId : 'direct') + '/' + resolved.filePath + '/' + request.watchKey;
    let watchId = [...watches].find(([, entry]) => entry.key === key && entry.sender === event.sender)?.[0];
    if (!watchId && watches.size < 12) {
      watchId = randomUUID();
      const entry = { key, sender: event.sender, timer: null, watcher: null };
      try {
        // 监听目录才能捕获编辑器通过替换文件进行的保存。
        entry.watcher = fs.watch(path.dirname(resolved.filePath), (_type, name) => {
          if (name && String(name).toLowerCase() !== path.basename(resolved.filePath).toLowerCase()) return;
          clearTimeout(entry.timer);
          entry.timer = setTimeout(() => {
            if (!event.sender.isDestroyed()) event.sender.send('file-preview:changed', { watchId });
          }, 180);
        });
        entry.watcher.on('error', () => closeWatch(watchId));
        watches.set(watchId, entry);
        if (!watchedSenders.has(event.sender)) {
          watchedSenders.add(event.sender);
          event.sender.once('destroyed', () => {
            for (const [id, watched] of watches) if (watched.sender === event.sender) closeWatch(id);
          });
        }
      } catch {
        watchId = undefined;
      }
    }
    return { ...data, watchId };
  }));
  ipcMain.handle('file-preview:list-dir', run(async (_event, request) => listWorkspaceDirectory(request, getAuthToken)));
  ipcMain.handle('file-preview:search', run(async (_event, request) => searchWorkspaceFiles(request, getAuthToken)));
  ipcMain.handle('file-preview:read-attachment', run(async (_event, request) => readWorkspaceAttachment(request, getAuthToken)));
  ipcMain.handle('file-preview:read-image', run(async (_event, request) => readWorkspaceImage(request, getAuthToken)));
  ipcMain.handle('file-preview:open-session-attachment', run(async (_event, request) =>
    openSessionAttachment(request, getAuthToken, { shell })));
  // 只落盘不交给系统程序：右键的「在文件管理器中打开」与「预览」都要先拿这份临时副本的绝对路径
  ipcMain.handle('file-preview:materialize-session-attachment', run(async (_event, request) => {
    const { path: filePath } = await materializeSessionAttachment(request, getAuthToken);
    return { path: filePath };
  }));
  ipcMain.handle('design-doc:write', run(async (_event, request) => writeDesignDocument(request, getAuthToken)));
  ipcMain.handle('file-preview:unwatch', run(async (event, id) => {
    if (watches.get(id)?.sender === event.sender) closeWatch(id);
  }));
  ipcMain.handle('file-preview:open', run(async (_event, request) => {
    const { filePath } = await resolveWorkspaceFile(request, getAuthToken);
    if (!OPEN_SAFE_EXTENSIONS.has(path.extname(filePath).toLowerCase())) throw new Error('该文件请通过“定位”选择编辑器打开');
    const error = await shell.openPath(filePath);
    if (error) throw new Error('没有可用的默认程序，请在文件夹中选择编辑器');
  }));
  ipcMain.handle('file-preview:reveal', run(async (_event, request) => {
    const { filePath } = await resolveWorkspaceFile(request, getAuthToken);
    shell.showItemInFolder(filePath);
  }));
  return () => [...watches.keys()].forEach(closeWatch);
}

module.exports = { registerFilePreview, writeDesignDocument, DESIGN_PATH_PATTERN, resolveContainedFile, resolvePreviewFile, resolveAbsoluteFile, readTextPreview, readImagePreview, imageMimeForPreview, readWorkspaceAttachment, readWorkspaceImage, openSessionAttachment, materializeSessionAttachment, sanitizeAttachmentFileName, resolveLocalBase, listWorkspaceDirectory, searchWorkspaceFiles, paginateDirectory, walkWorkspace, clearWorkspaceRootCache, IGNORED_NAMES, MAX_BYTES, MENTION_ATTACHMENT_MAX_BYTES, MENTION_IMAGE_MAX_BYTES, PREVIEW_IMAGE_MIME_BY_EXT, PREVIEW_IMAGE_MAX_BYTES, OPEN_SAFE_EXTENSIONS, ATTACHMENT_OPEN_SAFE_EXTENSIONS };
