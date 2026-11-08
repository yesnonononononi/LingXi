#!/usr/bin/env node
/**
 * 阶段二端到端验收（计划书 §6 六项）—— 一条命令可被别人复跑。
 *
 * <p><b>链路</b>：自己起样板 dev server（5199, strictPort, `LINGXI_GLIDE_SAMPLE=1`）→
 * 自己起假后端（只回答 `session → workspaceId → hostDir`，用来证明主进程的工作区解析来自后端而不是渲染层）→
 * 用 Electron 打开**真实**面板进编辑通道（`tests/glidePhase2.driver.cjs`）→ 断言两层 frame →
 * 走编辑器 UI 改一次文字 + 一次圆角 → <b>本脚本自己读磁盘</b>断言 `src/App.tsx` 真有差异 →
 * 复原文件 → 停服 → 断言副作用回收与端口释放。</p>
 *
 * <p><b>D6 成功口径</b>：磁盘证据缺失一律非 0 退出并打印「缺少磁盘证据」。
 * 界面说成功不算数，只有源文件变了才算数。</p>
 *
 * <p><b>产物</b>：全部在 `frontend/node_modules/.tmp/glide-phase2/`，默认结束即删，`--keep` 保留。</p>
 *
 * <p><b>产线</b>：分三段跑，因为三段的 dev server 形态互斥（见 {@link startSampleDevServer} 的说明）：</p>
 * <ol>
 *   <li>不带源码标记插件：浏览可交互（分区 1）+ <b>无源码映射 → 明确拒绝 + 磁盘零差异</b>（T06-B）；</li>
 *   <li>带插件：在编辑器里真改文字/圆角并落盘（分区 2–6）；</li>
 *   <li>带插件 + 把 `glide:prefill` 强制改成失败：验 fail-soft 的界面表现（T06-D）。</li>
 * </ol>
 *
 * <p>用法：</p>
 * <pre>
 *   node scripts/verify-glide-phase2.mjs               # 全跑
 *   node scripts/verify-glide-phase2.mjs --section=3   # 只跑第 3 项（前置步骤会自动补齐）
 *   node scripts/verify-glide-phase2.mjs --keep        # 保留产物
 * </pre>
 */
import {spawn} from 'node:child_process';
import {createServer} from 'node:http';
import net from 'node:net';
import fs from 'node:fs/promises';
import fsSync from 'node:fs';
import path from 'node:path';
import process from 'node:process';
import {fileURLToPath} from 'node:url';

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_ROOT = path.resolve(SCRIPT_DIR, '..');
const SAMPLE_ROOT = path.join(FRONTEND_ROOT, 'samples', 'glide-react-sample');
const SAMPLE_APP = path.join(SAMPLE_ROOT, 'src', 'App.tsx');
const OUTPUT_DIR = path.join(FRONTEND_ROOT, 'node_modules', '.tmp', 'glide-phase2');
const ARTIFACT_DIR = path.join(OUTPUT_DIR, 'artifacts');
const METADATA_FILE = 'glide-components.json';
const DEV_PORT = 5199;

/** 计划的六项验收（与计划书 §6 一一对应）。 */
const SECTION_TITLES = {
  1: '侧栏看到 Glide 与同一个真实项目页面，Preview 模式可点击/输入/滚动/路由跳转',
  2: '设计模式选中按钮看到属性，且选中不触发业务动作',
  3: '改一次文字 + 一个样式属性，文件有对应差异',
  4: '核对目标端口、深层路径、query、hash；调整视口后选框正确',
  5: '其他 frame / 旧连接的消息不能改当前项目',
  6: '实际 Electron 中两层 iframe、最大化、关闭后进程清理',
};

/** 写入用的期望值（与 driver 保持一致）。 */
const EXPECTED_TEXT = '点我加一 · 已改';
const EXPECTED_RADIUS = /borderTopLeftRadius\s*:\s*['"]16px['"]/;

/**
 * 解析命令行参数。
 *
 * @returns {{sections: number[], keep: boolean, narrowed: boolean}} 选中的分区、是否保留产物、
 *   是否是「只跑某几项」的窄化调用（窄化时不跑附加的 fail-soft 段，让单项复跑足够快）。
 */
function parseArgs() {
  const requested = new Set();
  let keep = false;
  for (const raw of process.argv.slice(2)) {
    if (raw === '--keep') {
      keep = true;
      continue;
    }
    if (raw.startsWith('--section=')) {
      for (const piece of raw.slice('--section='.length).split(',')) {
        const value = Number(piece.trim());
        if (Number.isInteger(value) && value >= 1 && value <= 6) {
          requested.add(value);
        }
      }
    }
  }
  const sections = requested.size ? [...requested].sort((a, b) => a - b) : [1, 2, 3, 4, 5, 6];
  return {sections, keep, narrowed: requested.size > 0};
}

/**
 * 取一个空闲端口。
 *
 * @returns {Promise<number>} 端口号。
 */
async function freePort() {
  const server = net.createServer();
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const {port} = server.address();
  await new Promise((resolve) => server.close(resolve));
  return port;
}

/**
 * 端口是否仍在监听。
 *
 * @param {number} port 端口。
 * @returns {Promise<boolean>} 有监听为 true。
 */
async function portListening(port) {
  return new Promise((resolve) => {
    const socket = new net.Socket();
    let settled = false;
    const done = (value) => {
      if (settled) return;
      settled = true;
      socket.destroy();
      resolve(value);
    };
    socket.setTimeout(700);
    socket.once('connect', () => done(true));
    socket.once('timeout', () => done(false));
    socket.once('error', () => done(false));
    socket.connect(port, '127.0.0.1');
  });
}

/**
 * 轮询等待条件成立。
 *
 * @param {() => Promise<boolean>|boolean} predicate 条件。
 * @param {string} description 说明。
 * @param {number} timeoutMs 超时。
 * @returns {Promise<void>} 条件成立。
 */
async function waitFor(predicate, description, timeoutMs = 60000) {
  const started = Date.now();
  while (Date.now() - started < timeoutMs) {
    if (await predicate()) {
      return;
    }
    await new Promise((resolve) => setTimeout(resolve, 200));
  }
  throw new Error(`等待超时(${timeoutMs}ms): ${description}`);
}

/**
 * 起假后端：只回答编辑通道解析工作区要用的两个端点。
 *
 * <p>故意**只**实现这两条：主进程能拿到工作区根目录，就说明它走的是后端解析，
 * 而不是渲染层传上来的路径（渲染层根本没传路径）。</p>
 *
 * @returns {Promise<{baseUrl: string, close: () => Promise<void>}>} 服务信息。
 */
async function startFakeBackend() {
  const server = createServer((request, response) => {
    const url = request.url || '';
    const json = (body) => {
      response.writeHead(200, {'Content-Type': 'application/json; charset=utf-8'});
      response.end(JSON.stringify(body));
    };
    if (/^\/session\/\d+$/.test(url)) {
      json({code: 1, data: {id: 1, workspaceId: 1}});
      return;
    }
    if (url === '/workspace/find/1') {
      json({code: 1, data: {id: 1, hostDir: SAMPLE_ROOT}});
      return;
    }
    response.writeHead(404, {'Content-Type': 'application/json; charset=utf-8'});
    response.end(JSON.stringify({code: 0, message: 'not found'}));
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const {port} = server.address();
  return {
    baseUrl: `http://127.0.0.1:${port}`,
    close: () => new Promise((resolve) => server.close(resolve)),
  };
}

/**
 * 起样板 dev server。
 *
 * <p>⚠️ `stamped` 必须由调用方显式指定，因为这两件事互斥：</p>
 * <ul>
 *   <li><b>浏览通道（阶段一语义）</b>：用户的 dev server 不该装 Glide 源码标记插件。装了之后
 *       上游桥接脚本会在任何 iframe 里激活（判据只有 `window !== window.top`），
 *       于是设计模式的捕获阶段监听会把点击全部吞掉 —— 浏览通道就不再可交互了。</li>
 *   <li><b>编辑通道</b>：必须有 `data-gl-source`，否则没有源码定位，无法写回。</li>
 * </ul>
 * <p>所以验收必须分两段跑：先在不带插件的服务上验浏览交互，再带插件验编辑。</p>
 *
 * @param {boolean} stamped 是否启用 Glide 源码标记插件。
 * @returns {Promise<{stop: () => Promise<void>, log: () => string}>} 句柄。
 */
async function startSampleDevServer(stamped) {
  const viteBin = path.join(SAMPLE_ROOT, 'node_modules', 'vite', 'bin', 'vite.js');
  if (!fsSync.existsSync(viteBin)) {
    throw new Error(`样板工程依赖未安装（缺 ${viteBin}），请先在 samples/glide-react-sample 执行 npm install`);
  }
  const logFile = path.join(OUTPUT_DIR, stamped ? 'sample-devserver.log' : 'sample-devserver-plain.log');
  await fs.mkdir(OUTPUT_DIR, {recursive: true});
  const logHandle = fsSync.openSync(logFile, 'w');
  const env = {...process.env, BROWSER: 'none'};
  if (stamped) {
    env.LINGXI_GLIDE_SAMPLE = '1';
  } else {
    delete env.LINGXI_GLIDE_SAMPLE;
  }
  const child = spawn(process.execPath, [viteBin, '--port', String(DEV_PORT), '--strictPort'], {
    cwd: SAMPLE_ROOT,
    env,
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: true,
  });
  let output = '';
  const capture = (chunk) => {
    const text = String(chunk);
    output += text;
    try {
      fsSync.writeSync(logHandle, text);
    } catch {
      /* 日志写入失败不影响主流程 */
    }
  };
  child.stdout.on('data', capture);
  child.stderr.on('data', capture);
  let exited = false;
  child.once('exit', () => {
    exited = true;
  });
  const stop = async () => {
    if (child.exitCode === null) {
      child.kill();
      await new Promise((resolve) => {
        const timer = setTimeout(resolve, 5000);
        child.once('exit', () => {
          clearTimeout(timer);
          resolve();
        });
      });
    }
    // 端口必须真的释放：vite 的子进程有时比父进程晚退，等到底再放行。
    for (let attempt = 0; attempt < 40; attempt += 1) {
      if (!(await portListening(DEV_PORT))) {
        break;
      }
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
    try {
      fsSync.closeSync(logHandle);
    } catch {
      /* 已关闭 */
    }
  };
  await waitFor(async () => {
    if (exited) {
      throw new Error(`样板 dev server 提前退出：\n${output}`);
    }
    if (!(await portListening(DEV_PORT))) {
      return false;
    }
    try {
      const response = await fetch(`http://localhost:${DEV_PORT}/`, {signal: AbortSignal.timeout(2000)});
      return response.ok;
    } catch {
      return false;
    }
  }, `样板 dev server 在 ${DEV_PORT} 就绪（${stamped ? '带源码标记插件' : '不带插件'}）`);
  // 就绪后再稳一下，确认它没有在「刚就绪就崩」的窗口里退出。
  await new Promise((resolve) => setTimeout(resolve, 800));
  if (exited) {
    throw new Error(`样板 dev server 就绪后立即退出：\n${output}`);
  }
  return {stop, log: () => output};
}

/**
 * 调 git（用于取基线状态与复原文件）。
 *
 * @param {string[]} args git 参数。
 * @returns {Promise<{code: number, stdout: string, stderr: string}>} 结果。
 */
function git(args) {
  return new Promise((resolve) => {
    const child = spawn('git', args, {cwd: FRONTEND_ROOT, windowsHide: true});
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (chunk) => {
      stdout += String(chunk);
    });
    child.stderr.on('data', (chunk) => {
      stderr += String(chunk);
    });
    child.once('exit', (code) => resolve({code: code ?? 1, stdout, stderr}));
  });
}

/**
 * 取样板工程相对 `frontend/` 的 git pathspec（git 命令的 cwd 是 frontend）。
 *
 * @returns {string} 形如 `samples/glide-react-sample`。
 */
function samplePathspec() {
  return path.relative(FRONTEND_ROOT, SAMPLE_ROOT).split(path.sep).join('/');
}

/**
 * 写入可能触及的目录（Edits 只会落到源码上）。
 *
 * <p>基线检查与复原都**只覆盖这个范围**：样板工程的 `package.json` / `package-lock.json`
 * 属于工程配置，验收脚本没有理由去动它们，更不该在复原时把它们回滚。</p>
 *
 * @returns {string} 形如 `samples/glide-react-sample/src`。
 */
function sampleSourcePathspec() {
  return `${samplePathspec()}/src`;
}

/**
 * 读文件内容（不存在返回空串）。
 *
 * @param {string} file 绝对路径。
 * @returns {Promise<string>} 内容。
 */
async function readFileOrEmpty(file) {
  try {
    return await fs.readFile(file, 'utf8');
  } catch {
    return '';
  }
}

/**
 * 清掉上一次异常退出留下的运行时副作用。
 *
 * <p>只删 Glide 自己的运行产物（`glide-components.json` / `.glide-*.tmp`）：
 * 这两类文件的出现只可能来自本工具链，删掉它们不会碰到用户源码。</p>
 *
 * @returns {Promise<void>} 完成。
 */
async function removeRuntimeLeftovers() {
  const metadata = path.join(SAMPLE_ROOT, METADATA_FILE);
  if (fsSync.existsSync(metadata)) {
    await fs.rm(metadata, {force: true}).catch(() => undefined);
    console.log('e2e: 清理上次运行残留的 glide-components.json');
  }
  let names = [];
  try {
    names = await fs.readdir(SAMPLE_ROOT);
  } catch {
    names = [];
  }
  for (const name of names.filter((item) => /^\.glide-.*\.tmp$/.test(item))) {
    await fs.rm(path.join(SAMPLE_ROOT, name), {force: true}).catch(() => undefined);
    console.log(`e2e: 清理上次运行残留的 ${name}`);
  }
}

/**
 * 主流程。
 *
 * @returns {Promise<void>} 完成。
 */
async function main() {
  const {sections, keep, narrowed} = parseArgs();
  await fs.mkdir(ARTIFACT_DIR, {recursive: true});

  console.log(`phase2 e2e: 分区=${sections.join(',')} 产物=${OUTPUT_DIR}${keep ? '（保留）' : ''}`);
  if (!fsSync.existsSync(path.join(FRONTEND_ROOT, 'build', 'glide', 'node_modules', '@srivarsank', 'glide', 'dist', 'cli.js'))) {
    console.error('缺少 Glide 运行时，请先执行 npm run glide:runtime');
    process.exit(2);
  }
  if (!fsSync.existsSync(SAMPLE_APP)) {
    console.error(`缺少样板工程源码 ${SAMPLE_APP}`);
    process.exit(2);
  }

  // 基线：先清掉上一次异常退出留下的运行时副作用（元数据 / 临时文件），
  // 再要求 samples 下**被跟踪**的文件干净 —— 否则复原会把别人的改动一起丢弃。
  await removeRuntimeLeftovers();
  const baseline = await git(['status', '--short', '--', sampleSourcePathspec()]);
  if (baseline.code !== 0) {
    console.error(`无法读取 git 状态：${baseline.stderr}`);
    process.exit(2);
  }
  if (baseline.stdout.trim() !== '') {
    console.error(`样板工程工作树不干净，拒绝运行（避免复原时误删他人改动）：\n${baseline.stdout}`);
    process.exit(2);
  }
  const beforeSource = await readFileOrEmpty(SAMPLE_APP);
  if (!beforeSource) {
    console.error('缺少磁盘证据：无法读取 src/App.tsx');
    process.exit(2);
  }

  const backend = await startFakeBackend();
  const failures = [];
  /** 两段跑的驱动结论合并到这里。 */
  const merged = {ok: true, error: '', sections: {}, evidence: {}};
  let diskEvidence = null;
  /** 本次真正跑过的编辑器端口（收集清理证据用）。 */
  const editorPorts = [];

  /**
   * 跑一段：起指定形态的 dev server → 跑驱动 → 收结论。
   *
   * @param {number[]} phaseSections 这一段要跑的分区。
   * @param {boolean} stamped dev server 是否启用 Glide 源码标记插件。
   * @param {string[]} [extraArgs] 追加给驱动的参数。
   * @returns {Promise<void>} 完成。
   */
  const runPhase = async (phaseSections, stamped, extraArgs = []) => {
    if (!phaseSections.length && !extraArgs.length) {
      return;
    }
    console.log(`e2e: 阶段 sections=${phaseSections.join(',') || '(无)'} 源码标记=${stamped ? '开' : '关'}${extraArgs.length ? ` 追加=${extraArgs.join(' ')}` : ''}`);
    const devServer = await startSampleDevServer(stamped);
    try {
      const result = await runDriver(phaseSections, backend.baseUrl, extraArgs);
      if (!result.ok) {
        merged.ok = false;
        merged.error = merged.error || result.error;
      }
      for (const [key, value] of Object.entries(result.sections || {})) {
        merged.sections[key] = value;
      }
      Object.assign(merged.evidence, result.evidence || {});
      if (result.evidence && Number(result.evidence.editorPort) > 0) {
        editorPorts.push(Number(result.evidence.editorPort));
      }
    } finally {
      const log = devServer.log();
      await devServer.stop();
      if (log.trim() === '') {
        console.error('e2e: 样板 dev server 没有输出日志（可能是启动失败）');
      }
    }
  };

  try {
    // 浏览通道（阶段一语义）要求用户 dev server **不装** Glide 插件：装了之后上游桥接会在
    // 任何 iframe 里拦截点击，浏览就不再可交互（这是上游设计，不是我们的 bug）。
    const browseSections = sections.filter((section) => section === 1);
    const editSections = sections.filter((section) => section !== 1);
    // 验收 5 前半句（无源码映射 → 拒绝写入）只能跑在**不装插件**的这一段：那才是普通用户的 dev server。
    const extraBrowseArgs = sections.includes(1) ? ['--nosource=1'] : [];
    await runPhase(browseSections, false, extraBrowseArgs);
    await runPhase(editSections, true);
    // prefill fail-soft（T06-D）单独一段：它要先把 glide:prefill 换成强制失败，不能和正常写入混跑。
    // 窄化调用（--section=N）时跳过，保证单项复跑足够快；全量跑一定包含这段。
    const runPrefillPhase = !narrowed || sections.includes(1);
    if (runPrefillPhase) {
      await runPhase([], true, ['--prefill-fail=1']);
    }

    for (const section of sections) {
      const entry = merged.sections[section];
      if (!entry || !entry.ok) {
        failures.push(`分区 ${section} 未通过：${SECTION_TITLES[section]}${entry ? '' : '（无结论）'}`);
      }
    }
    if (!merged.ok) {
      failures.push(`Electron 驱动失败：${firstLines(merged.error, 12)}`);
    }

    // ---- 验收 5 前半句：无源码映射 → 明确拒绝 + 磁盘零差异（T06-B）----
    if (sections.includes(1)) {
      const entry = merged.sections.nosource;
      const detail = entry && entry.ok ? entry.detail || {} : null;
      if (!detail) {
        failures.push('验收 5 前半句未通过：无源码映射 → 拒绝写入（无结论）');
      } else {
        if (Number(detail.sourceCount) !== 0) {
          failures.push(`验收 5 前半句前提不成立：页面里仍有 ${detail.sourceCount} 个 data-gl-source`);
        }
        if (!detail.bannerMatched) {
          failures.push('验收 5 前半句未通过：编辑器没有给出「无可编辑源码映射」的拒绝原因');
        }
        if (!detail.diskUnchanged) {
          failures.push(`缺少磁盘证据：无源码映射时源码被改动（${detail.bytes}）`);
        }
      }
    }
    // ---- prefill fail-soft：界面真的给了手工粘贴提示，且不阻塞（T06-D）----
    if (runPrefillPhase) {
      const entry = merged.sections.prefill;
      if (!entry || !entry.ok) {
        failures.push('prefill fail-soft 未通过：界面提示与不阻塞断言无结论');
      }
    }

    // ---- 旧连接失效（T06-C 的 e2e 侧）：切会话后旧编辑器端口必须真的关了 ----
    if (sections.includes(5)) {
      const entry = merged.sections.stale;
      const detail = entry && entry.ok ? entry.detail || {} : null;
      if (!detail) {
        failures.push('分区 5 附属断言未通过：切会话后旧连接失效（无结论）');
      } else {
        if (detail.oldPortClosed !== true) {
          failures.push(`分区 5 附属断言未通过：旧编辑器端口 ${detail.oldEditorPort} 仍在监听（旧连接还能再连）`);
        }
        if (!(Number(detail.generationAfter) > Number(detail.generationBefore))) {
          failures.push('分区 5 附属断言未通过：切会话没有换代');
        }
        if (detail.unchanged !== true) {
          failures.push('分区 5 附属断言未通过：切会话过程中项目文件被改动');
        }
      }
    }

    // ---- 磁盘证据（D6：界面说成功不算，源文件变了才算）----
    diskEvidence = await collectDiskEvidence(beforeSource, sections);
    if (sections.includes(3)) {
      if (!diskEvidence.textWritten) {
        failures.push('缺少磁盘证据：src/App.tsx 里找不到本次写入的文字');
      }
      if (!diskEvidence.radiusWritten) {
        failures.push('缺少磁盘证据：src/App.tsx 里找不到本次写入的圆角样式');
      }
      if (!diskEvidence.changed) {
        failures.push('缺少磁盘证据：src/App.tsx 与写入前完全相同');
      }
      if (diskEvidence.textWritten && diskEvidence.radiusWritten) {
        console.log(`e2e: 磁盘证据 OK（${diskEvidence.diffStat || 'diff 见上文'}）`);
        console.log(`e2e: 差异片段 ${JSON.stringify(diskEvidence.snippet)}`);
      }
    }
  } catch (error) {
    failures.push(error instanceof Error ? error.message : String(error));
  } finally {
    await backend.close();
  }

  // ---- 复原文件（写入必须还原，交付前 git status 只能有源码改动）----
  const restore = await git(['checkout', '--', sampleSourcePathspec()]);
  if (restore.code !== 0) {
    failures.push(`复原样板工程失败：${restore.stderr.trim()}`);
  }
  const afterRestore = await git(['status', '--short', '--', sampleSourcePathspec()]);

  // ---- 副作用回收与端口释放 ----
  const cleanup = await collectCleanupEvidence(editorPorts);
  if (!cleanup.metadataReclaimed) {
    failures.push('清理失败：glide-components.json 未回收');
  }
  if (cleanup.tempFiles.length) {
    failures.push(`清理失败：残留临时文件 ${cleanup.tempFiles.join(',')}`);
  }
  if (!cleanup.devPortFree) {
    failures.push(`清理失败：${DEV_PORT} 仍在监听`);
  }
  if (cleanup.stillListening.length) {
    failures.push(`清理失败：编辑器端口仍在监听 ${cleanup.stillListening.join(',')}`);
  }

  if (!keep) {
    // 中间态（浏览器 profile / 宿主页产物）先删，避免下一轮跑出「旧 profile」的假象。
    await fs.rm(path.join(OUTPUT_DIR, 'profile'), {recursive: true, force: true}).catch(() => undefined);
    await fs.rm(path.join(OUTPUT_DIR, 'host'), {recursive: true, force: true}).catch(() => undefined);
    await fs.rm(path.join(OUTPUT_DIR, 'userData'), {recursive: true, force: true}).catch(() => undefined);
  }

  // ---- 汇总 ----
  console.log('');
  for (const section of sections) {
    const entry = merged.sections[section];
    if (entry && entry.ok) {
      console.log(`${section} OK  ${SECTION_TITLES[section]}`);
      if (section === 4 && entry.detail && entry.detail.rectRecomputed === 'MANUAL') {
        console.log('   4 附加项 MANUAL：编辑器内部选框状态不可读，视口重算以「元素仍被选中」为证据');
      }
    } else {
      console.log(`${section} FAIL ${SECTION_TITLES[section]}`);
    }
  }
  if (diskEvidence) {
    console.log(
      `磁盘: changed=${diskEvidence.changed} text=${diskEvidence.textWritten} radius=${diskEvidence.radiusWritten} 复原=${afterRestore.stdout.trim() === '' ? '已复原' : '残留改动'}`,
    );
  }
  console.log(
    `清理: glide-components.json=${cleanup.metadataReclaimed ? '已回收' : '仍在'} tmp=${cleanup.tempFiles.length} 5199=${cleanup.devPortFree ? '已释放' : '仍监听'} 编辑器端口=${cleanup.editorPorts.join(',') || '(未用到)'}=${cleanup.stillListening.length ? '仍监听' : '已释放'}`,
  );
  const noSourceDetail = merged.sections.nosource && merged.sections.nosource.detail;
  if (noSourceDetail) {
    console.log(
      `无源码映射: data-gl-source=${noSourceDetail.sourceCount} 拒绝文案=${noSourceDetail.bannerMatched ? '已给出' : '缺失'} 磁盘 ${noSourceDetail.bytes}（未改动=${noSourceDetail.diskUnchanged}）${noSourceDetail.partial ? ` ${noSourceDetail.partial}` : ''}`,
    );
  }
  const prefillDetail = merged.sections.prefill && merged.sections.prefill.detail;
  if (prefillDetail) {
    console.log(
      `prefill fail-soft: phase=${prefillDetail.state.phase} applied=${prefillDetail.state.prefillApplied} .prefill-hint=${prefillDetail.dom.hasHint ? '出现' : '缺失'} 错误态=${prefillDetail.dom.hasErrorBlock || prefillDetail.dom.hasRoleAlert ? '有' : '无'} 后续交互=${prefillDetail.innerFrameLoaded ? '未阻塞' : '阻塞'} 文案=${JSON.stringify(prefillDetail.dom.text)}`,
    );
  }
  const staleDetail = merged.sections.stale && merged.sections.stale.detail;
  if (staleDetail) {
    console.log(
      `旧连接: 旧编辑器端口=${staleDetail.oldEditorPort} 已关闭=${staleDetail.oldPortClosed} 换代=${staleDetail.generationBefore}→${staleDetail.generationAfter} 磁盘未改=${staleDetail.unchanged}`,
    );
  }
  if (failures.length) {
    console.error('');
    for (const failure of failures) {
      console.error(`FAILED: ${failure}`);
    }
    if (failures.some((item) => item.includes('缺少磁盘证据'))) {
      console.error('FAILED: 缺少磁盘证据（D6 禁止静默放行）');
    }
    await finalizeArtifacts(keep);
    process.exit(1);
  }
  console.log('');
  console.log(`phase2 e2e OK: ${sections.length}/6`);
  await finalizeArtifacts(keep);
  process.exit(0);
}

/**
 * 收尾产物：默认删干净，`--keep` 才留。
 *
 * <p>「默认结束即删」是交付纪律的一部分：产物目录里存着浏览器 profile、宿主页构建与截图，
 * 留着会让下一轮跑出「上一轮的残留状态」，也会让别人的工作区变脏。</p>
 *
 * @param {boolean} keep 是否保留。
 * @returns {Promise<void>} 完成。
 */
async function finalizeArtifacts(keep) {
  if (keep) {
    console.log(`产物保留在 ${OUTPUT_DIR}`);
    return;
  }
  await fs.rm(OUTPUT_DIR, {recursive: true, force: true}).catch(() => undefined);
  console.log(`产物已删除（--keep 可保留）：${OUTPUT_DIR}`);
}

/**
 * 取字符串前若干行，避免把整段堆栈糊进汇总。
 *
 * @param {string} value 原始文本。
 * @param {number} lines 行数。
 * @returns {string} 截断后的文本。
 */
function firstLines(value, lines) {
  return String(value || '')
    .split(/\r?\n/)
    .slice(0, lines)
    .join(' | ');
}

/**
 * 运行 Electron 驱动并读回它的结论。
 *
 * @param {number[]} sections 要跑的分区。
 * @param {string} backendBase 假后端地址。
 * @param {string[]} [extraArgs] 追加给驱动的参数（如 `--nosource=1`）。
 * @returns {Promise<Record<string, any>>} result.json 内容。
 */
async function runDriver(sections, backendBase, extraArgs = []) {
  const electronBinary = path.join(FRONTEND_ROOT, 'node_modules', 'electron', 'cli.js');
  const driver = path.join(FRONTEND_ROOT, 'tests', 'glidePhase2.driver.cjs');
  if (!fsSync.existsSync(electronBinary)) {
    throw new Error('找不到 electron（node_modules/electron/cli.js）');
  }
  const args = [
    driver,
    `--sections=${sections.join(',')}`,
    `--backend=${backendBase}`,
    `--sample=${SAMPLE_ROOT}`,
    `--output=${OUTPUT_DIR}`,
    `--port=${DEV_PORT}`,
    ...extraArgs,
  ];
  const code = await new Promise((resolve) => {
    const child = spawn(process.execPath, [electronBinary, ...args], {
      cwd: FRONTEND_ROOT,
      env: {...process.env, ELECTRON_DISABLE_SECURITY_WARNINGS: '1'},
      stdio: ['ignore', 'inherit', 'inherit'],
      windowsHide: true,
    });
    child.once('exit', (exitCode) => resolve(exitCode ?? 1));
  });
  const raw = await readFileOrEmpty(path.join(OUTPUT_DIR, 'result.json'));
  if (!raw) {
    return {ok: false, error: `驱动没有落结论文件（退出码 ${code}）`, sections: {}};
  }
  const parsed = JSON.parse(raw);
  if (code !== 0 && parsed.ok) {
    parsed.ok = false;
    parsed.error = parsed.error || `驱动退出码 ${code}`;
  }
  return parsed;
}

/**
 * 收集磁盘证据：直接读源文件，与写入前的内容对比。
 *
 * @param {string} beforeSource 写入前的源码。
 * @param {number[]} sections 本次跑的分区。
 * @returns {Promise<Record<string, any>>} 证据。
 */
async function collectDiskEvidence(beforeSource, sections) {
  const after = await readFileOrEmpty(SAMPLE_APP);
  const diff = await git(['diff', '--stat', '--', sampleSourcePathspec()]);
  const snippetLines = after
    .split(/\r?\n/)
    .map((line, index) => ({line, index}))
    .filter((item) => item.line.includes(EXPECTED_TEXT) || /borderTopLeftRadius/.test(item.line))
    .slice(0, 6);
  return {
    sections,
    changed: after !== beforeSource,
    textWritten: after.includes(EXPECTED_TEXT),
    radiusWritten: EXPECTED_RADIUS.test(after),
    diffStat: (diff.stdout || '').trim().split(/\r?\n/).slice(-1)[0] || '',
    snippet: snippetLines.map((item) => `${item.index + 1}: ${item.line.trim()}`),
    bytes: `${beforeSource.length} → ${after.length}`,
  };
}

/**
 * 收集清理证据：元数据回收、临时文件、端口释放。
 *
 * <p>端口断言只针对**本次运行真正用到的**端口（编辑器端口由驱动从界面状态读回），
 * 不用端口段扫描 —— 段扫描会把别人机器上常驻的代理端口也算进来。</p>
 *
 * @param {number[]} editorPorts 本次运行用到的编辑器端口。
 * @returns {Promise<Record<string, any>>} 证据。
 */
async function collectCleanupEvidence(editorPorts) {
  const metadataReclaimed = !fsSync.existsSync(path.join(SAMPLE_ROOT, METADATA_FILE));
  let tempFiles = [];
  try {
    tempFiles = (await fs.readdir(SAMPLE_ROOT)).filter((name) => /^\.glide-.*\.tmp$/.test(name));
  } catch {
    tempFiles = [];
  }
  const stillListening = [];
  for (const port of editorPorts) {
    if (await portListening(port)) {
      stillListening.push(port);
    }
  }
  const devPortFree = !(await portListening(DEV_PORT));
  return {metadataReclaimed, tempFiles, devPortFree, editorPorts: editorPorts, stillListening};
}

main().catch((error) => {
  console.error('phase2 e2e FAILED');
  console.error(error);
  process.exit(1);
});
