#!/usr/bin/env node
/**
 * 构建期 adapter：把美术三套异构 `manifest.json` 归一到唯一运行时形态。
 *
 * <p><b>为什么必须有这一层：</b>6 批 manifest 不是一套契约，是<b>三种写法并存</b>——</p>
 * <ul>
 *   <li><b>`legacy-v1`</b>（`sit`）：`files[]` 扁平条目，`display` 是 156×234，单帧静姿；</li>
 *   <li><b>`files-sequences-v2`</b>（`lie`）：`files[]` + `sequences{down,neutral,up}` +
 *       `aliases`（7 个帧位只有 3 张不同像素），**`frames` 字段为 0**——
 *       任何"按 frames 遍历"的写法都会把整批当成空批次；</li>
 *   <li><b>`frames-nested-v3`</b>（`sleep/walk/run/jump`）：`frames[]` 里嵌
 *       `master{bbox}`（母版域）+ `native{bbox}`（native 域），父帧还有扁平 `bbox`。</li>
 * </ul>
 *
 * <p><b>允许各批不同，但归一的动作必须显式：</b>每批一个 adapter，字段按白名单消费，
 * 遇到<b>未知结构或字段漂移一律硬失败</b>（抛出中文原因），绝不"猜一下继续跑"。
 * 异构性因此被关在构建期，运行时只认 `frontend/pet-poses.json`（零分支）。</p>
 *
 * <p><b>不改美术文件</b>：本模块只读 `plugins/desktop-pet/art/poses/&lt;batch&gt;/manifest.json`，
 * 不扫目录（美术正在 `poses/jump/` 并行产右向帧，未登记文件当它不存在 ⇒ 零抖动）。</p>
 *
 * <p><b>两处采集规则（都踩过坑）：</b></p>
 * <ol>
 *   <li>墨迹 bbox 一律换成 <b>native 域</b>：v3 有 `native.bbox` 就直接用，
 *       否则用母版 `bbox ÷ masterScale`；</li>
 *   <li>`bodyAnchor` 是 **native 域**，`anchor` 是母版域且<b>不进运行时清单</b>
 *       （`anchor.y / 2` 在 4 个直立批"碰巧"等于 `bodyAnchor.y`，在 lie/sleep 差 13.5
 *       native ⇒ 运行时只许读 `bodyAnchor`）。</li>
 * </ol>
 *
 * @module scripts/pet-pose-adapters
 */
import { createHash } from 'node:crypto';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { dirname, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

/** 美术源根（相对仓库根，排障用；引擎不读）。 */
export const SOURCE_ROOT = 'plugins/desktop-pet/art/poses';

/**
 * 工程侧显式登记的**可播清单**（`playable` 的唯一来源）。
 *
 * <p>美术 6 批 `status` 全是 `awaiting-static-review`——"已交付"与"被工程接受"是两件事。
 * 改这个常量必须同时改 `tests/petPoseAdapters.test.ts` 的期望，不可能"悄悄跑起来"。</p>
 *
 * <p><b>切片 2 起的形态：</b>`sit`（单帧静止 `hold`）+ `walk`/`run`（左右各一条 `cycle`）
 * + `jump`（左右各一条 `once`）。三批的左/右锚点全部来自美术 manifest 的**实测**值
 * （`run` 是 `{1:836, -1:700}`、`jump` 同值），没有任何一条走画布镜像推导——
 * 这是 G-P7 的判据，不是本文件的承诺：`byFacingSource === 'mirror-derived'` 的 accepted 批次
 * 会被门禁直接判红。</p>
 *
 * <p><b>切片 3 起的形态：</b>再加 `lie`（单条 `enter` = 趴下过程 + 趴着不动，`hold-last`；
 * 加单条 `exit` = 起身，`return-stand`）与 `sleep`（**两条片段**：`cycle` = 呼吸三帧 × 1800 ms
 * 循环，`exit` = 单帧 `startle` × 300 ms 回站姿；`curled` 明确不导出，见 `NESTED_CLIP_PLANS`）。
 * 两批都是**单朝向静态批**：`isFacingSensitive()` 从数据算出它们不按朝向分流，
 * 运行时忽略 `facing` 参数（设计 §4.3 裁决 Ⅰ + Ⅲ）。</p>
 */
export const ACCEPTED_BATCHES = Object.freeze(['sit', 'walk', 'run', 'jump', 'lie', 'sleep']);

/** 每批的 adapter 归属（显式登记，不做启发式猜测；检测结果与它不符即硬失败）。 */
export const BATCH_SPECS = Object.freeze([
  Object.freeze({ posture: 'sit', adapter: 'legacy-v1' }),
  Object.freeze({ posture: 'lie', adapter: 'files-sequences-v2' }),
  Object.freeze({ posture: 'sleep', adapter: 'frames-nested-v3' }),
  Object.freeze({ posture: 'walk', adapter: 'frames-nested-v3' }),
  Object.freeze({ posture: 'run', adapter: 'frames-nested-v3' }),
  Object.freeze({ posture: 'jump', adapter: 'frames-nested-v3' }),
]);

/**
 * 帧时长（毫秒）**由工程侧拥有**：美术 6 批里 0 个时序字段（`duration|frameMs|fps|timing|loop`
 * 全部未命中），任务书 §8 明确"速度/停留时长属配置，交工程侧"。
 *
 * <p><b>`sit` 从本切片起没有条目</b>：坐姿不再是"单帧静止"，而是 gif-v1 的**眨眼循环**
 * （7 个帧位 / 合计 6.61 s）。它的帧序与逐帧时长由美术 `supplemental/gif-v1/manifest.json`
 * 的 `clips.sit_blink` 直接声明，见 {@link SUPPLEMENTAL_FRAMES}。工程侧若再写一份
 * `hold: 0` 或把 7 个数字抄进来，就是**第二份时序真源**——美术一调眨眼节奏，
 * 两处必然漂移，而"到底按哪个播"没有答案。所以 sit 的条目随眨眼接入一起删掉，
 * `petPoseAdapters.test.ts` 的金丝雀改成"每批要么有工程侧时序、要么有补充时序来源"。</p>
 *
 * <p><b>`lie` 从切片 3 起没有 `hold` 项</b>：趴下过程与趴着不动在**构建期合并**成单条 `enter`
 * （设计 §4.2 方案 B），`hold` 片段不再产出。留着 `hold: 0` 会变成一个"没有任何消费者"的常量
 * ——门禁里每一条没有真实读者的常量最后都会腐化成谎话，所以它随合并一起删掉。</p>
 */
export const FRAME_TIMING = Object.freeze({
  lie: Object.freeze({ enter: 120, exit: 120 }),
  sleep: Object.freeze({ cycle: 1800, exit: 300 }),
  walk: Object.freeze({ cycle: 110 }),
  run: Object.freeze({ cycle: 90 }),
  jump: Object.freeze({ once: 130 }),
});

/**
 * 补充资产根（相对仓库根）：`supplemental/gif-v1` 是坐姿眨眼的**母版与逐帧时长的唯一真源**。
 *
 * <p>它不在 `plugins/desktop-pet/art/poses/` 下——那里是 6 个姿态批的目录，每批一个
 * `manifest.json`。gif-v1 是**跨批次的补充包**（坐姿眨眼 / 坐姿抱云 / 靠近互动 / 云朵反馈），
 * manifest 结构与 6 批不同，所以单独登记，而不是塞进 sit 的 manifest
 * （`docs/assets/**` 一个字节都不许改）。</p>
 */
export const SUPPLEMENTAL_ROOT = 'plugins/desktop-pet/art/supplemental/gif-v1';

/**
 * **补充帧 / 补充片段计划**：美术 `supplemental/` 下的资产如何落进**已有姿态批次**。
 *
 * <p><b>为什么需要这张表：</b>`sit` 是切片 1 的单帧静姿交付，而"坐着"应该会眨眼。
 * 眨眼母版（`supplemental/gif-v1/frames/sit_blink@2x.png`，2048×3072，与 sit 批的母版域逐像素同尺寸）
 * 和逐帧时序都在 gif-v1 里，**但 gif-v1 没说"落进哪个运行时片段"**——这层映射是工程裁决，
 * 必须显式写下来并被测试钉住，不许在 adapter 里靠字符串猜。</p>
 *
 * <p><b>帧序和逐帧时长不在这里写死</b>：`clips[].frameMs` 由构建期从
 * `manifestPath` + `clipKey` 指向的美术 manifest 读取（见 {@link readSupplementalClip}）。
 * 硬编码一份"看起来一样"的数字 = 第二份真源，美术调一次眨眼节奏就会静默脱钩。</p>
 *
 * <p><b>为什么 `inkNative` 是"继承而不是测量"：</b>美术 `sourceMode` 原文是
 * "仅采纳声明区域，原图轮廓、alpha、脚底与区域外像素保持不变"，而 `sit_blink` 的声明区域
 * （眼部两片蒙版：x 326~620 / y 748~845 native）**严格落在 `sit_neutral` 的墨迹框内部**
 * （105~918 / 375~1455）⇒ "眨眼帧的墨迹包围盒与坐姿中性帧逐值相同"是**可证明的推论**，
 * 不是猜测（`tests/petPoseAdapters.test.ts` 有包含性断言，区域一越界就红）。</p>
 *
 * <p><b>为什么片段叫 `cycle` 并且要 `replaces: 'hold'`：</b>`PoseController.pickClip` 的候选序是
 * `hold → cycle → once → enter`。两者并存时 `hold` 永远先命中 ⇒ 眨眼**永远不会播**，
 * 而数据、体积、时序全部合法、门禁一条都不红（G-P11 正是为这类死片段设的判据）。
 * 所以这里**替换**掉 `hold`：坐姿从"一张静止画"变成"坐着眨眼（7 帧 / 6.61 s 循环）"。</p>
 */
export const SUPPLEMENTAL_FRAMES = Object.freeze({
  sit: Object.freeze({
    /** 补充时序真源（相对仓库根）：帧序与逐帧时长的**唯一**出处。 */
    manifestPath: `${SUPPLEMENTAL_ROOT}/manifest.json`,
    /** gif manifest 里对应的片段键。 */
    clipKey: 'sit_blink',
    /** 补充帧（合并进本批 `frames`）。`masterFile` 相对**批次目录**。 */
    frames: Object.freeze([
      Object.freeze({
        id: 'sit_blink',
        masterFile: '../../supplemental/gif-v1/frames/sit_blink@2x.png',
        /** 墨迹 bbox / 锚点 / 支撑脚都继承这个帧（理由见上方注释）。 */
        inkFrom: 'sit_neutral',
        /** 美术 manifest 的 `masks` 键（包含性断言用，见 petPoseAdapters.test.ts）。 */
        proofKey: 'sit_blink',
      }),
    ]),
    /** 补充片段：**替换**同名旧片段（`replaces`），替换后旧片段不再产出。 */
    clips: Object.freeze([
      Object.freeze({
        id: 'cycle',
        replaces: 'hold',
        /** 帧序/时长从 `manifestPath` 的 `clips.clipKey` 读，这里不重复。 */
        timingFrom: 'manifest',
        loop: true,
        onEnd: null,
      }),
    ]),
  }),
});

/**
 * 定位仓库根。
 *
 * <p>优先用调用方给的 `repoRoot`（`build-pet-poses.mjs` 与测试都传），缺省时从本模块位置上两级推：
 * `&lt;repo&gt;/frontend/scripts/` → `&lt;repo&gt;`。**不做启发式搜索**（往上找 git 目录在多
 * worktree 场景下会指错树），并要求 `plugins/desktop-pet/art` 真的存在——推错树时立刻硬失败，
 * 而不是读到一个"恰好也有 supplemental"的别处。</p>
 *
 * @param {{repoRoot?: string}} [options] 选项
 * @param {string} batch 批次名（报错用）
 * @returns {string} 仓库根绝对路径
 */
function repoRootOf(options, batch) {
  if (options && typeof options.repoRoot === 'string' && options.repoRoot.length > 0) {
    return resolve(options.repoRoot);
  }
  const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
  if (!existsSync(resolve(repoRoot, 'plugins', 'desktop-pet', 'art'))) {
    throw new PoseAdapterError(
      `无法定位仓库根：${repoRoot} 下没有 plugins/desktop-pet/art（补充资产的根）。请显式传 repoRoot`,
      batch,
    );
  }
  return repoRoot;
}

/**
 * 读取补充时序真源（gif manifest 的 `clips.<clipKey>`）。
 *
 * <p>**缺文件即硬失败**：坐姿眨眼的帧序与逐帧时长只存在于这份 manifest 里，读不到就没有
 * "退化成静止"这种选项——那会静默丢掉一整个用户可见的功能（坐着不会眨眼了），
 * 而所有既有判据仍然全绿。</p>
 *
 * @param {{manifestPath: string, clipKey: string}} plan {@link SUPPLEMENTAL_FRAMES} 的一项
 * @param {string} batch 批次名
 * @param {{repoRoot?: string}} [options] 选项
 * @returns {{frames: string[], frameMs: number[], loop: boolean, manifestSha256: string}} 时序
 */
function readSupplementalClip(plan, batch, options = {}) {
  const repoRoot = repoRootOf(options, batch);
  const manifestPath = resolve(repoRoot, plan.manifestPath);
  if (!existsSync(manifestPath)) {
    throw new PoseAdapterError(
      `补充时序真源不存在：${plan.manifestPath}（${plan.clipKey} 的帧序与逐帧时长只在这里）`,
      batch,
    );
  }
  const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
  const clip = manifest?.clips?.[plan.clipKey];
  if (clip === null || typeof clip !== 'object') {
    throw new PoseAdapterError(
      `补充 manifest 里没有 clips.${plan.clipKey}（SUPPLEMENTAL_FRAMES 的登记过期了）`,
      batch,
    );
  }
  const frames = requireArray(clip.frames, `clips.${plan.clipKey}.frames`, batch).map((id) =>
    requireString(id, `clips.${plan.clipKey}.frames[]`, batch),
  );
  const frameMs = requireArray(clip.frameMs, `clips.${plan.clipKey}.frameMs`, batch).map((ms) =>
    requireNumber(ms, `clips.${plan.clipKey}.frameMs[]`, batch),
  );
  if (frames.length !== frameMs.length) {
    throw new PoseAdapterError(
      `clips.${plan.clipKey} 的 frames=${frames.length} 与 frameMs=${frameMs.length} 不等长：` +
        '少一个时长就等于给某一帧编了个数',
      batch,
    );
  }
  if (frames.length === 0) {
    throw new PoseAdapterError(`clips.${plan.clipKey} 没有任何帧位`, batch);
  }
  for (const [index, ms] of frameMs.entries()) {
    if (!(ms > 0)) {
      throw new PoseAdapterError(
        `clips.${plan.clipKey}.frameMs[${index}]=${JSON.stringify(ms)} 不是正数：循环片段里填 0 等于永不推进`,
        batch,
      );
    }
  }
  if (clip.loop !== true) {
    throw new PoseAdapterError(
      `clips.${plan.clipKey}.loop=${JSON.stringify(clip.loop)}：坐姿眨眼必须是循环片段` +
        '（非循环会播完就停，而坐姿没有"播完该去哪"的语义）',
      batch,
    );
  }
  return {
    frames,
    frameMs,
    loop: true,
    manifestSha256: sha256OfFile(manifestPath),
  };
}

/**
 * `frames-nested-v3` 批次的**片段计划**（哪些帧进哪一条片段、哪些帧**明确不导出**）。
 *
 * <p><b>为什么 sleep 需要这张表：</b>sleep 的 5 帧不是"一条动画的 5 个节拍"，而是
 * **两种语义混在一起**——呼吸三帧（`neutral`/`breathIn`/`breathOut`）是睡着时的循环，
 * `startle`（睁眼惊醒）是**睡→醒的过渡**、`curled`（蜷缩成团）是**深睡阶段**的姿态。
 * 按"整批帧进同一条 `cycle`"归一时，用户看到的是**每 9 秒睁一次眼再缩成一团**，
 * 而这条循环由 `SLEEPY_AFTER_IDLE_MS=60000` **自动触发** —— 观感缺陷是必然的，不是偶然。</p>
 *
 * <p>所以 sleep 的编排在这里**显式表达**（而不是在运行时加分支）：</p>
 * <ol>
 *   <li>`cycle` = 呼吸三帧 × 1800 ms、`loop:true`（5.4 秒一轮，只有呼吸）；</li>
 *   <li>`exit` = `['startle']` 单帧 × 300 ms、`loop:false`、`onEnd:'return-stand'`
 *       ——睡→醒时先睁一次眼（300 ms 是"一个睁眼该被看见的长度"），再起身。
 *       这样 sleep 不再是"没有 exit 只能硬切"（`pendingStand` 的降级路径仍然保留，
 *       给真正没有 exit 的批次用）；</li>
 *   <li>`curled` **不进入任何片段、也不导出运行资产**（见 `dropped`）：它属于将来的
 *       "深睡阶段"，母版 `plugins/desktop-pet/art/poses/sleep/sleep_curled@2x.png`
 *       一个字节都不动、留在原处。把它留在帧表里而不进片段会立刻变成 G-P4 孤儿帧
 *       （帧存在、没被任何 clip 引用 ⇒ 白占体积且永远不播）。</li>
 * </ol>
 *
 * <p>**覆盖率纪律**：manifest 里出现、但既没被片段引用、也没登记到 `dropped` 的帧会让构建
 * **硬失败**——将来美术给 sleep 补帧时，必须显式决定"播"还是"不播"，不许静默丢弃
 * （静默丢弃 = 美术的活永远没人看见；静默保留 = 孤儿帧）。</p>
 */
export const NESTED_CLIP_PLANS = Object.freeze({
  sleep: Object.freeze({
    clips: Object.freeze([
      Object.freeze({
        id: 'cycle',
        frames: Object.freeze(['neutral', 'breathIn', 'breathOut']),
        loop: true,
        onEnd: null,
      }),
      Object.freeze({
        id: 'exit',
        frames: Object.freeze(['startle']),
        loop: false,
        onEnd: 'return-stand',
      }),
    ]),
    dropped: Object.freeze([
      Object.freeze({
        id: 'curled',
        reason: '蜷缩成团 = 深睡阶段的姿态，混进睡着循环会变成"每 5.4 秒缩成一团"（用户可见缺陷）；母版保留，将来接"深睡阶段"',
      }),
    ]),
  }),
});

/**
 * 未登记批次的降级原因（**常量**，不随美术 manifest 抖动；否则 `--check` 会天天红）。
 *
 * <p><b>纪律：`ACCEPTED_BATCHES` 里有的批次，这里就不许有理由。</b>
 * "已 accepted 却仍写着 deferred 原因"会造出一个幽灵：门禁的提醒行会继续对用户说
 * "walk 未导出"，而它其实每一拍都在播。所以切片 2 翻 accepted 的**同一批**里
 * 删掉了 walk/run/jump 三条，切片 3 翻 `lie`/`sleep` 的**同一批**里也删掉了它们的理由
 * ——现在这里必须是**空表**（6 批全部 accepted）。空表不是"暂时没人填"，
 * 而是"当前没有任何未导出批次"这条事实本身；将来新增批次时按同一纪律先登记理由。</p>
 */
export const DEFERRED_REASONS = Object.freeze({});

/** 姿态态下显式交付的降级（"没做"与"做坏了"必须是两句不同的话）。 */
export const POSE_DEGRADATIONS = Object.freeze(['no-face-overlay', 'no-blink']);

/** adapter 名（与 `src/poses/types.ts` 的联合类型逐字一致）。 */
export const ADAPTER_IDS = Object.freeze(['legacy-v1', 'files-sequences-v2', 'frames-nested-v3']);

/**
 * G-08 的硬阈值：同批同 facing 的帧锚点与批级 `bodyAnchor` 之差的上限（native px）。
 *
 * <p>数值来自设计 §A1.7：2 native px ≈ 0.3 CSS px，肉眼不可见；超过它就意味着某帧的接地基线
 * 与整批不一致（"跳脚"）。<b>这是守门值，任何"当前这批差 3.1 就先放过去"的改动都是错的。</b></p>
 */
export const ANCHOR_SPREAD_MAX_NATIVE = 2;

/**
 * adapter 失败（结构不认识 / 字段漂移 / 数据自相矛盾）。
 *
 * <p>单独一个错误类型，是为了让构建脚本能把它和"文件读不到"分开报——
 * 前者是契约问题（要改 adapter 或美术），后者是环境问题（要检出资产）。</p>
 */
export class PoseAdapterError extends Error {
  /**
   * @param {string} message 中文原因
   * @param {string} [batch] 出问题的批次
   */
  constructor(message, batch = '') {
    super(batch ? `[${batch}] ${message}` : message);
    this.name = 'PoseAdapterError';
    this.batch = batch;
  }
}

/**
 * 断言是对象（非数组、非 null）。
 *
 * @param {unknown} value 原始值
 * @param {string} name 字段路径
 * @param {string} batch 批次名（报错用）
 * @returns {Record<string, unknown>} 对象
 */
function requireObject(value, name, batch) {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    throw new PoseAdapterError(`${name} 必须是对象，实际为 ${JSON.stringify(value)}`, batch);
  }
  return value;
}

/**
 * 断言是有限数值。
 *
 * @param {unknown} value 原始值
 * @param {string} name 字段路径
 * @param {string} batch 批次名
 * @returns {number} 数值
 */
function requireNumber(value, name, batch) {
  const num = Number(value);
  if (!Number.isFinite(num)) {
    throw new PoseAdapterError(`${name} 必须是有限数值，实际为 ${JSON.stringify(value)}`, batch);
  }
  return num;
}

/**
 * 断言是非空字符串。
 *
 * @param {unknown} value 原始值
 * @param {string} name 字段路径
 * @param {string} batch 批次名
 * @returns {string} 字符串
 */
function requireString(value, name, batch) {
  if (typeof value !== 'string' || value.length === 0) {
    throw new PoseAdapterError(`${name} 必须是非空字符串，实际为 ${JSON.stringify(value)}`, batch);
  }
  return value;
}

/**
 * 断言是非空数组。
 *
 * @param {unknown} value 原始值
 * @param {string} name 字段路径
 * @param {string} batch 批次名
 * @returns {unknown[]} 数组
 */
function requireArray(value, name, batch) {
  if (!Array.isArray(value) || value.length === 0) {
    throw new PoseAdapterError(`${name} 必须是非空数组`, batch);
  }
  return value;
}

/**
 * 从文件名得到运行时帧 id（去掉 `@2x.png` 与目录前缀）。
 *
 * @param {string} file 源文件名（如 `sit_neutral@2x.png`）
 * @returns {string} 帧 id（如 `sit_neutral`）
 */
export function frameIdOf(file) {
  const base = String(file).split('/').pop() ?? '';
  const trimmed = base.replace(/@\d+x\.png$/i, '').replace(/\.png$/i, '');
  if (trimmed.length === 0) throw new PoseAdapterError(`无法从文件名推出帧 id：${file}`);
  return trimmed;
}

/**
 * 读母版倍率（两种写法：`masterScale: 2` 或 `masterScale: { factor: 2 }`）。
 *
 * @param {unknown} raw 原始值
 * @param {string} batch 批次名
 * @returns {number} 倍率（1 或 2）
 */
export function masterScaleOf(raw, batch) {
  const value = typeof raw === 'object' && raw !== null ? raw.factor : raw;
  const factor = requireNumber(value, 'masterScale', batch);
  if (!(factor >= 1)) throw new PoseAdapterError(`masterScale 必须 ≥1，实际为 ${factor}`, batch);
  return factor;
}

/**
 * 按结构识别 adapter（**识别结果必须与 `BATCH_SPECS` 的登记一致**，否则硬失败）。
 *
 * @param {Record<string, unknown>} manifest 美术 manifest
 * @param {string} batch 批次名
 * @returns {'legacy-v1'|'files-sequences-v2'|'frames-nested-v3'} adapter 名
 */
export function detectAdapter(manifest, batch) {
  const hasFrames = Array.isArray(manifest.frames) && manifest.frames.length > 0;
  const hasSequences = typeof manifest.sequences === 'object' && manifest.sequences !== null;
  const hasFiles = Array.isArray(manifest.files) && manifest.files.length > 0;
  if (hasFrames) return 'frames-nested-v3';
  if (hasSequences && hasFiles) return 'files-sequences-v2';
  if (hasFiles) return 'legacy-v1';
  throw new PoseAdapterError(
    `manifest 结构不认识（frames=${JSON.stringify(manifest.frames ?? null)}，` +
      `sequences=${hasSequences}，files=${hasFiles}）：三种已知形态都不是，拒绝猜`,
    batch,
  );
}

/**
 * 读取可选数值（缺省 / null 都返回 null）。
 *
 * @param {unknown} value 原始值
 * @param {string} name 字段路径
 * @param {string} batch 批次名
 * @returns {number|null} 数值或 null
 */
function optionalNumber(value, name, batch) {
  if (value === undefined || value === null) return null;
  return requireNumber(value, name, batch);
}

/**
 * 归一化美术自报的锚点离散度（`bodyAnchor.spreadNative` 可能是标量，也可能是按朝向的对象）。
 *
 * <p><b>为什么必须收下它：</b>G-08 的判据是"同批同 facing 的帧锚点与批级锚点差 ≤ 2 native"。
 * 逐帧锚点只在美术的 `measuredNativeTorsoX` 文本里（`sleep_neutral:732.74 sleep_breath_in:732.75…`），
 * 运行时不重算，所以<b>美术自报的汇总值就是唯一证据</b>。把它丢掉，G-08 会退化成恒等式
 * （自造锚点 ⇒ 差恒为 0 ⇒ 永远绿）。</p>
 *
 * @param {unknown} spreadRaw 原始 `spreadNative`
 * @param {unknown} maxDeviationRaw 原始 `maxDeviationNative`
 * @param {string} batch 批次名
 * @returns {{spreadNative: number|null, maxDeviationNative: number|null}} 归一后的离散度
 */
export function normalizeAnchorSpread(spreadRaw, maxDeviationRaw, batch) {
  let spread = null;
  if (spreadRaw !== undefined && spreadRaw !== null) {
    if (typeof spreadRaw === 'object') {
      // 多朝向批（`run`）逐朝向报：取最大值作为"批内最坏情况"
      const values = Object.entries(spreadRaw).map(([facing, value]) =>
        requireNumber(value, `bodyAnchor.spreadNative['${facing}']`, batch),
      );
      spread = values.length === 0 ? null : Math.max(...values);
    } else {
      spread = requireNumber(spreadRaw, 'bodyAnchor.spreadNative', batch);
    }
  }
  const maxDeviation = optionalNumber(maxDeviationRaw, 'bodyAnchor.maxDeviationNative', batch);
  for (const [label, value] of [
    ['spreadNative', spread],
    ['maxDeviationNative', maxDeviation],
  ]) {
    if (value === null) continue;
    if (value < 0) throw new PoseAdapterError(`bodyAnchor.${label} 不能为负，实际为 ${value}`, batch);
    if (value > ANCHOR_SPREAD_MAX_NATIVE) {
      throw new PoseAdapterError(
        `bodyAnchor.${label}=${value} 超过 G-08 上限 ${ANCHOR_SPREAD_MAX_NATIVE} native：` +
          '同批帧锚点与批级锚点差太大，说明这批帧不是同一个接地基线（不许放宽阈值）',
        batch,
      );
    }
  }
  return { spreadNative: spread, maxDeviationNative: maxDeviation };
}

/**
 * 归一化批级锚点（native 域），并为缺席朝向做**显式**降级。
 *
 * <p>规则（顺序固定）：</p>
 * <ol>
 *   <li>manifest 有 `bodyAnchor.byFacing` ⇒ 按朝向取，源记为 `measured-per-facing`；</li>
 *   <li>没有 `byFacing` ⇒ 批级单值套两个朝向，源记为 `batch-single`；</li>
 *   <li>有 `byFacing` 但缺某个朝向（`jump` 右向帧在产时正是这种状态）⇒ 该朝向按画布镜像
 *       推导（`nativeCanvas.width − x`），源记为 `mirror-derived`，并写进 `warnings`。
 *       <b>绝不静默</b>：推导出来的锚点会进包络断言，将来对不上就是红。</li>
 * </ol>
 *
 * @param {Record<string, unknown>} manifest 美术 manifest
 * @param {number} nativeCanvasWidth native 画布宽
 * @param {string} batch 批次名
 * @returns {{byFacing: Record<string,{x:number,y:number}>, byFacingSource: string, spreadNative: number|null, maxDeviationNative: number|null, warnings: string[]}}
 *   归一后的锚点
 */
export function normalizeBodyAnchor(manifest, nativeCanvasWidth, batch) {
  const raw = requireObject(manifest.bodyAnchor, 'bodyAnchor', batch);
  const baseX = requireNumber(raw.x, 'bodyAnchor.x', batch);
  const baseY = requireNumber(raw.y, 'bodyAnchor.y', batch);
  const spread = normalizeAnchorSpread(raw.spreadNative, raw.maxDeviationNative, batch);
  const declared = raw.byFacing;
  const warnings = [];
  if (declared === undefined) {
    // 单值兜底：两个朝向同值。这是 v2/v1 的正常形态（正面或卧姿不区分朝向）。
    return {
      byFacing: { '-1': { x: baseX, y: baseY }, '1': { x: baseX, y: baseY } },
      byFacingSource: 'batch-single',
      ...spread,
      warnings,
    };
  }
  const byFacingRaw = requireObject(declared, 'bodyAnchor.byFacing', batch);
  const byFacing = {};
  let derived = false;
  for (const facing of ['-1', '1']) {
    const entry = byFacingRaw[facing];
    if (entry === undefined) {
      const mirrored = nativeCanvasWidth - baseX;
      byFacing[facing] = { x: mirrored, y: baseY };
      derived = true;
      warnings.push(
        `bodyAnchor.byFacing 缺少朝向 ${facing} 的实测值，已按画布镜像推导 x=${mirrored}` +
          `（native 画布宽 ${nativeCanvasWidth} − 批级 ${baseX}）`,
      );
      continue;
    }
    const item = requireObject(entry, `bodyAnchor.byFacing['${facing}']`, batch);
    byFacing[facing] = {
      x: requireNumber(item.x, `bodyAnchor.byFacing['${facing}'].x`, batch),
      y: requireNumber(item.y, `bodyAnchor.byFacing['${facing}'].y`, batch),
    };
  }
  return { byFacing, byFacingSource: derived ? 'mirror-derived' : 'measured-per-facing', ...spread, warnings };
}

/**
 * 把一块母版 bbox 换成 native bbox。
 *
 * @param {Record<string, unknown>|null} nativeBbox 已有的 native bbox（可空）
 * @param {Record<string, unknown>} masterBbox 母版 bbox
 * @param {number} factor 倍率
 * @param {string} batch 批次名
 * @param {string} label 报错用的字段路径
 * @returns {{left:number, top:number, right:number, bottom:number}} native bbox
 */
function toNativeBbox(nativeBbox, masterBbox, factor, batch, label) {
  if (nativeBbox) {
    const box = requireObject(nativeBbox, `${label}.native.bbox`, batch);
    return {
      left: requireNumber(box.left, `${label}.native.bbox.left`, batch),
      top: requireNumber(box.top, `${label}.native.bbox.top`, batch),
      right: requireNumber(box.right, `${label}.native.bbox.right`, batch),
      bottom: requireNumber(box.bottom, `${label}.native.bbox.bottom`, batch),
    };
  }
  const box = requireObject(masterBbox, `${label}.bbox`, batch);
  return {
    left: requireNumber(box.left, `${label}.bbox.left`, batch) / factor,
    top: requireNumber(box.top, `${label}.bbox.top`, batch) / factor,
    right: requireNumber(box.right, `${label}.bbox.right`, batch) / factor,
    bottom: requireNumber(box.bottom, `${label}.bbox.bottom`, batch) / factor,
  };
}

/**
 * 造一条 clip（自动按 facing 分组；多朝向批次得到一对 clip）。
 *
 * @param {string} id 片段基础 id
 * @param {Array<{id:string, facing:number}>} frames 片段帧（按播放顺序）
 * @param {boolean} loop 是否循环
 * @param {number} frameMs 每帧时长
 * @param {'hold-last'|'return-stand'} [onEnd] 收尾动作
 * @returns {Array<Record<string, unknown>>} clip 列表（单朝向 → 1 条；多朝向 → 每朝向 1 条）
 */
export function buildClips(id, frames, loop, frameMs, onEnd) {
  const byFacing = new Map();
  for (const frame of frames) {
    const list = byFacing.get(frame.facing) ?? [];
    list.push(frame.id);
    byFacing.set(frame.facing, list);
  }
  const facings = [...byFacing.keys()].sort((a, b) => a - b);
  return facings.map((facing) => ({
    id,
    facing,
    frames: byFacing.get(facing),
    loop,
    frameMs: byFacing.get(facing).map(() => frameMs),
    ...(onEnd === undefined ? {} : { onEnd }),
  }));
}

/**
 * 归一化 `legacy-v1`（`sit`）：`files[]` 扁平条目 + 单帧静姿 **+ 补充帧/补充片段**。
 *
 * <p><b>本切片的形态：</b>`sit` 不再是"一张静止画"，而是"坐着眨眼（7 帧 / 6.61 s 循环）"。
 * 眨眼那 3 个节拍用的母版在 `supplemental/gif-v1/` 下（美术另一条交付线的产物，只读），
 * 由 {@link SUPPLEMENTAL_FRAMES} 显式登记；帧序与逐帧时长则**构建期从美术 manifest 读**，
 * 工程侧不留第二份数字。</p>
 *
 * <p><b>覆盖率纪律</b>：`frames` 里的每一帧都必须被某条片段引用（否则是孤儿帧，白占体积、
 * 永远不播），补充片段引用的每一帧也必须在帧表里（否则永远播不出来）。两侧都硬失败。</p>
 *
 * @param {Record<string, unknown>} manifest 美术 manifest
 * @param {string} batch 批次名
 * @param {{repoRoot?: string}} [options] 选项（补充时序真源要定位到仓库根）
 * @returns {Record<string, unknown>} 归一后的批次草稿
 */
function adaptLegacyV1(manifest, batch, options = {}) {
  const canvas = requireObject(manifest.canvas, 'canvas', batch);
  const nativeCanvas = requireObject(manifest.nativeSourceCanvas, 'nativeSourceCanvas', batch);
  const factor = masterScaleOf(manifest.masterScale, batch);
  const files = requireArray(manifest.files, 'files', batch);
  const anchor = normalizeBodyAnchor(manifest, requireNumber(nativeCanvas.width, 'nativeSourceCanvas.width', batch), batch);
  const facing = -1;
  const frames = {};
  for (const entry of files) {
    const file = requireObject(entry, 'files[]', batch);
    const id = frameIdOf(requireString(file.file, 'files[].file', batch));
    const ink = toNativeBbox(null, file.bbox, factor, batch, `files[${id}]`);
    const foot = Array.isArray(manifest.contactPoints?.foot) ? Number(manifest.contactPoints.foot[0]) : Number.NaN;
    frames[id] = {
      id,
      facing,
      sourceFile: requireString(file.file, 'files[].file', batch),
      inkNative: ink,
      anchorNative: anchor.byFacing[String(facing)],
      airborneGapNative: 0,
      supportFootX: Number.isFinite(foot) ? foot / factor : null,
    };
  }
  const supplemental = SUPPLEMENTAL_FRAMES[batch];
  // 补充帧：墨迹/锚点/支撑脚从 `inkFrom` 那一帧继承（理由见 SUPPLEMENTAL_FRAMES 的注释）
  for (const extra of supplemental?.frames ?? []) {
    if (frames[extra.id] !== undefined) {
      throw new PoseAdapterError(`补充帧 ${extra.id} 与 manifest 里的同名帧冲突（两处定义同一帧 id）`, batch);
    }
    const base = frames[extra.inkFrom];
    if (base === undefined) {
      throw new PoseAdapterError(
        `补充帧 ${extra.id} 要继承 ${extra.inkFrom} 的墨迹，但本批没有那一帧（继承链断了就不能猜）`,
        batch,
      );
    }
    frames[extra.id] = {
      id: extra.id,
      facing,
      sourceFile: requireString(extra.masterFile, `SUPPLEMENTAL_FRAMES.${batch}.${extra.id}.masterFile`, batch),
      inkNative: { ...base.inkNative },
      anchorNative: { ...base.anchorNative },
      airborneGapNative: base.airborneGapNative,
      supportFootX: base.supportFootX,
      /** 溯源：这一帧的几何是从哪一帧继承的（不进清单，排障用）。 */
      inheritedFrom: base.id,
    };
  }
  const frameIds = Object.keys(frames);
  if (supplemental === undefined && frameIds.length !== 1) {
    throw new PoseAdapterError(
      `legacy-v1 只支持单帧静姿批（未登记补充帧时），实际有 ${frameIds.length} 帧：` +
        '多帧请在 SUPPLEMENTAL_FRAMES 里显式登记（并说明每帧的墨迹从哪来）',
      batch,
    );
  }
  // 片段：有补充片段就按它们产出（`replaces` 指定的旧片段不再产出），否则退回单帧 hold
  const supplementalClips = supplemental?.clips ?? [];
  const clips =
    supplementalClips.length > 0
      ? supplementalClips.map((clip) => {
          // 帧序与逐帧时长**从美术 manifest 读**（唯一真源），本表只登记"落进哪条片段"。
          const timing = readSupplementalClip(
            { manifestPath: supplemental.manifestPath, clipKey: supplemental.clipKey },
            batch,
            options,
          );
          for (const frameId of timing.frames) {
            if (frames[frameId] === undefined) {
              throw new PoseAdapterError(
                `补充片段 ${clip.id} 引用了不存在的帧 ${frameId}（帧表里没有它就永远播不出来；` +
                  '请把它登记到 SUPPLEMENTAL_FRAMES 的 frames 里）',
                batch,
              );
            }
          }
          return {
            id: clip.id,
            facing,
            frames: [...timing.frames],
            loop: clip.loop === true,
            frameMs: [...timing.frameMs],
            ...(clip.onEnd === null || clip.onEnd === undefined ? {} : { onEnd: clip.onEnd }),
          };
        })
      : [
          {
            id: 'hold',
            facing,
            frames: frameIds,
            loop: false,
            frameMs: frameIds.map(() => {
              const timing = FRAME_TIMING[batch];
              return Number.isFinite(timing?.hold) ? timing.hold : 0;
            }),
            onEnd: 'hold-last',
          },
        ];
  // 覆盖率：替换掉旧片段后，帧表里不许留下"没有片段引用"的孤儿（白占体积、永远不播）
  const referenced = new Set(clips.flatMap((clip) => clip.frames));
  const orphans = frameIds.filter((id) => !referenced.has(id));
  if (orphans.length > 0) {
    throw new PoseAdapterError(
      `帧 ${orphans.join('、')} 没有被任何片段引用（孤儿帧）：要么让它进片段，要么把补充帧登记删掉`,
      batch,
    );
  }
  // `replaces` 的语义校验：它必须真的替换掉一条**旧片段**（否则这条登记是空话）
  for (const clip of supplementalClips) {
    if (clip.replaces !== undefined && clips.some((item) => item.id === clip.replaces)) {
      throw new PoseAdapterError(
        `补充片段 ${clip.id} 声明替换 ${clip.replaces}，但替换后 ${clip.replaces} 仍在产出：` +
          '两条主选择器候选会并存（G-P11 的死片段）',
        batch,
      );
    }
  }
  return {
    posture: batch,
    assetId: requireString(manifest.assetId, 'assetId', batch),
    status: requireString(manifest.status, 'status', batch),
    masterScale: factor,
    canvas: { width: requireNumber(canvas.width, 'canvas.width', batch), height: requireNumber(canvas.height, 'canvas.height', batch) },
    nativeCanvas: {
      width: requireNumber(nativeCanvas.width, 'nativeSourceCanvas.width', batch),
      height: requireNumber(nativeCanvas.height, 'nativeSourceCanvas.height', batch),
    },
    bodyAnchor: {
      byFacing: anchor.byFacing,
      byFacingSource: anchor.byFacingSource,
      spreadNative: anchor.spreadNative,
      maxDeviationNative: anchor.maxDeviationNative,
    },
    frames,
    clips,
    consumedKeys: supplemental === undefined
      ? ['canvas', 'nativeSourceCanvas', 'masterScale.factor', 'bodyAnchor.x', 'bodyAnchor.y', 'files[].file', 'files[].bbox', 'contactPoints.foot']
      : [
          'canvas',
          'nativeSourceCanvas',
          'masterScale.factor',
          'bodyAnchor.x',
          'bodyAnchor.y',
          'files[].file',
          'files[].bbox',
          'contactPoints.foot',
          `${SUPPLEMENTAL_ROOT}/manifest.json#clips.${supplemental.clipKey}.frames`,
          `${SUPPLEMENTAL_ROOT}/manifest.json#clips.${supplemental.clipKey}.frameMs`,
        ],
    aliasesResolved: [],
    warnings: anchor.warnings,
  };
}

/**
 * 归一化 `files-sequences-v2`（`lie`）：`files[]` + `sequences` + `aliases`。
 *
 * <p>`aliases` 是权威的等价关系（7 个帧位只有 3 张不同像素），必须真的用上：
 * 否则导出量凭空翻一倍（省 57%）。这里把被别名的帧指向目标文件的像素。</p>
 *
 * <p><b>片段形态（设计 §4.2 方案 B，构建期合并）：</b>产出**两条**片段——</p>
 * <ul>
 *   <li>`enter` = `sequences.down` + `sequences.neutral` 首尾相连（`down_01/down_02/down_03/neutral`，
 *       4 帧 × 120 ms，`loop:false` + `onEnd:'hold-last'`）⇒ 播完停在末帧，而末帧恰好就是
 *       "趴着不动"的静止画面，所以**动画与静止是同一个片段的结尾**，不存在"播完要接哪条"的问题；</li>
 *   <li>`exit` = `sequences.up`（3 帧 × 120 ms，`loop:false` + `onEnd:'return-stand'`）⇒ 起身。</li>
 * </ul>
 *
 * <p><b>不再产出 `hold`。</b>`pickClip` 的候选序里 `hold` 在 `enter` 之前，两者并存会让
 * `enter` 永远被遮住（数据全合法、门禁全绿、用户看不到趴下动画）。所以合并只留 `enter`，
 * 并用 G-P11 把"同姿态同朝向出现两条主选择器候选片段"判红，防止有人再把它加回来。</p>
 *
 * <p>`down_03` 与 `neutral` 是同一份像素（美术用 `aliases` 声明的等价），合并后时间轴上
 * 出现"连续两帧同内容" = 视觉上停顿 120 ms。这是"用时长表达停留"的正确形态，
 * 不是跳帧，也不需要把它压成 1 帧（那会丢掉 120 ms 的停留）。</p>
 *
 * @param {Record<string, unknown>} manifest 美术 manifest
 * @param {string} batch 批次名
 * @returns {Record<string, unknown>} 归一后的批次草稿
 */
function adaptFilesSequencesV2(manifest, batch) {
  const canvas = requireObject(manifest.canvas, 'canvas', batch);
  const nativeCanvas = requireObject(manifest.nativeSourceCanvas, 'nativeSourceCanvas', batch);
  const factor = masterScaleOf(manifest.masterScale, batch);
  const files = requireArray(manifest.files, 'files', batch);
  const nativeWidth = requireNumber(nativeCanvas.width, 'nativeSourceCanvas.width', batch);
  const anchor = normalizeBodyAnchor(manifest, nativeWidth, batch);
  const aliasesRaw = manifest.aliases === undefined ? {} : requireObject(manifest.aliases, 'aliases', batch);
  const aliases = {};
  for (const [from, to] of Object.entries(aliasesRaw)) {
    aliases[from] = requireString(to, `aliases['${from}']`, batch);
  }
  const facing = -1;
  /** 源文件名 → native bbox（解析别名用）。 */
  const inkByFile = {};
  for (const entry of files) {
    const file = requireObject(entry, 'files[]', batch);
    const name = requireString(file.file, 'files[].file', batch);
    inkByFile[name] = toNativeBbox(null, file.bbox, factor, batch, `files[${name}]`);
  }
  const resolveAlias = (name) => {
    let current = name;
    const seen = new Set();
    while (aliases[current] !== undefined) {
      if (seen.has(current)) throw new PoseAdapterError(`aliases 出现环：${[...seen].join(' → ')} → ${current}`, batch);
      seen.add(current);
      current = aliases[current];
    }
    return current;
  };
  const frames = {};
  const aliasesResolved = [];
  for (const entry of files) {
    const file = requireObject(entry, 'files[]', batch);
    const name = requireString(file.file, 'files[].file', batch);
    const target = resolveAlias(name);
    if (target !== name) aliasesResolved.push(`${name} → ${target}`);
    const ink = inkByFile[target];
    if (!ink) {
      throw new PoseAdapterError(`aliases['${name}'] 指向不存在的文件 ${target}`, batch);
    }
    const id = frameIdOf(name);
    frames[id] = {
      id,
      facing,
      sourceFile: target,
      inkNative: { ...ink },
      anchorNative: anchor.byFacing[String(facing)],
      airborneGapNative: 0,
      supportFootX: null,
    };
  }
  const sequences = requireObject(manifest.sequences, 'sequences', batch);
  const timing = FRAME_TIMING[batch];
  if (!timing) throw new PoseAdapterError(`没有为批次 ${batch} 定义帧时长（FRAME_TIMING 缺项）`, batch);
  /**
   * 把 `sequences.<name>` 解析成帧 id 列表（每个 id 必须已存在于 `files` 里）。
   *
   * @param {string} name 序列名（`down` / `neutral` / `up`）
   * @returns {string[]} 帧 id 列表；序列缺失时返回空数组（由调用方决定这算不算错）
   */
  const resolveSequence = (name) => {
    const list = sequences[name];
    if (list === undefined) return [];
    const names = requireArray(list, `sequences.${name}`, batch);
    return names.map((item) => {
      const id = frameIdOf(requireString(item, `sequences.${name}[]`, batch));
      if (!frames[id]) {
        throw new PoseAdapterError(`sequences.${name} 引用了 files 里没有的帧 ${id}`, batch);
      }
      return id;
    });
  };
  /**
   * 取某片段的帧时长并校验（**必须为正数**：`0` 会让推进逻辑停在原地，表现成"假动画"）。
   *
   * @param {string} clipId 片段 id（`enter` / `exit`）
   * @returns {number} 帧时长（毫秒）
   */
  const frameMsOf = (clipId) => {
    const ms = timing[clipId];
    if (typeof ms !== 'number' || !Number.isFinite(ms) || !(ms > 0)) {
      throw new PoseAdapterError(
        `FRAME_TIMING.${batch}.${clipId} 必须是正的有限数，实际为 ${JSON.stringify(ms)}`,
        batch,
      );
    }
    return ms;
  };

  const clips = [];
  // 方案 B（设计 §4.2(1)）：`down`（趴下过程）与 `neutral`（趴着不动）在**构建期**合并成
  // 单条 `enter`，帧序 = [down_01, down_02, down_03, neutral]、`hold-last` ⇒ 播完停在末帧
  // （= 静止趴姿），**不再产出 `hold`**。
  //
  // 为什么不产出 hold：`pickClip` 的候选序是 `['hold','cycle','once','enter']`，
  // 两者并存时 `enter` 会被 `hold` 永久遮住——而门禁一条都不会红（两条片段各自都合法）。
  // 那是"数据合法但一半永不可达"的设计缺陷，靠 G-P11 守，不靠这里"顺手也产一条 hold"。
  const enterFrames = [...resolveSequence('down'), ...resolveSequence('neutral')];
  if (enterFrames.length === 0) {
    throw new PoseAdapterError('sequences.down 与 sequences.neutral 都是空的：没有"进入姿态"可播', batch);
  }
  const enterMs = frameMsOf('enter');
  clips.push({
    id: 'enter',
    facing,
    frames: enterFrames,
    loop: false,
    frameMs: enterFrames.map(() => enterMs),
    onEnd: 'hold-last',
  });
  // 离开姿态（起身）：`up` 序列。缺 `up` 时不产出 `exit`（起身退化成硬切站姿，
  // 由 `pendingStand` 的既有降级路径承担），但绝不产出空的 `exit`（空片段会被判为假动画）。
  const exitFrames = resolveSequence('up');
  if (exitFrames.length > 0) {
    const exitMs = frameMsOf('exit');
    clips.push({
      id: 'exit',
      facing,
      frames: exitFrames,
      loop: false,
      frameMs: exitFrames.map(() => exitMs),
      onEnd: 'return-stand',
    });
  }
  if (clips.length === 0) throw new PoseAdapterError('sequences 里没有可播片段（down/neutral/up 全缺）', batch);
  return {
    posture: batch,
    assetId: requireString(manifest.assetId, 'assetId', batch),
    status: requireString(manifest.status, 'status', batch),
    masterScale: factor,
    canvas: { width: requireNumber(canvas.width, 'canvas.width', batch), height: requireNumber(canvas.height, 'canvas.height', batch) },
    nativeCanvas: { width: nativeWidth, height: requireNumber(nativeCanvas.height, 'nativeSourceCanvas.height', batch) },
    bodyAnchor: {
      byFacing: anchor.byFacing,
      byFacingSource: anchor.byFacingSource,
      spreadNative: anchor.spreadNative,
      maxDeviationNative: anchor.maxDeviationNative,
    },
    frames,
    clips,
    consumedKeys: ['canvas', 'nativeSourceCanvas', 'masterScale.factor', 'bodyAnchor.x', 'bodyAnchor.y', 'files[].file', 'files[].bbox', 'sequences.down', 'sequences.neutral', 'sequences.up', 'aliases'],
    aliasesResolved,
    warnings: anchor.warnings,
  };
}

/**
 * 归一化 `frames-nested-v3`（`sleep/walk/run/jump`）。
 *
 * <p>帧内 bbox 有三个候选（扁平 `bbox` 母版 / `master.bbox` 母版 / `native.bbox` native），
 * 取序固定为 **native → master → 扁平**：native 是实测原生，母版是它的 2× 最近邻放大，
 * 两者差 0.5 native（≈0.08 CSS），但"用哪个"必须定死，否则包络断言会在 0.1px 上抖。</p>
 *
 * @param {Record<string, unknown>} manifest 美术 manifest
 * @param {string} batch 批次名
 * @returns {Record<string, unknown>} 归一后的批次草稿
 */
function adaptFramesNestedV3(manifest, batch) {
  const canvas = requireObject(manifest.canvas, 'canvas', batch);
  const nativeCanvas = requireObject(manifest.nativeSourceCanvas, 'nativeSourceCanvas', batch);
  const factor = masterScaleOf(manifest.masterScale, batch);
  const nativeWidth = requireNumber(nativeCanvas.width, 'nativeSourceCanvas.width', batch);
  const anchor = normalizeBodyAnchor(manifest, nativeWidth, batch);
  const rawFrames = requireArray(manifest.frames, 'frames', batch);
  const defaultFacing = Number.isFinite(Number(manifest.bodyAnchor?.facing)) ? Number(manifest.bodyAnchor.facing) : -1;
  const frames = {};
  const ordered = [];
  for (const entry of rawFrames) {
    const file = requireObject(entry, 'frames[]', batch);
    const id = requireString(file.id, 'frames[].id', batch);
    if (frames[id]) throw new PoseAdapterError(`frames[] 出现重复 id ${id}`, batch);
    const facingRaw = file.facing === undefined ? defaultFacing : Number(file.facing);
    if (facingRaw !== -1 && facingRaw !== 1) {
      throw new PoseAdapterError(`frames[${id}].facing 只能是 -1 或 1，实际为 ${String(file.facing)}`, batch);
    }
    const facing = facingRaw === 1 ? 1 : -1;
    const masterBbox = file.master && file.master.bbox ? file.master.bbox : file.bbox;
    const nativeBbox = file.native && file.native.bbox ? file.native.bbox : null;
    if (!masterBbox && !nativeBbox) {
      throw new PoseAdapterError(`frames[${id}] 既没有 master.bbox 也没有 bbox/native.bbox：无处取墨迹`, batch);
    }
    const ink = toNativeBbox(nativeBbox, masterBbox ?? nativeBbox, factor, batch, `frames[${id}]`);
    const gapRaw = file.contactPoints?.airborneGap;
    // 美术用 `airborneGap: null` 表达"该帧贴地"（support 有值、双脚最低墨迹就在地面线上）。
    // 运行时的同一件事是数值 0：基线扣减公式 `top + gap` 里 null 会被弱化成 NaN 或跳过，
    // 而 G-14 要求 anticipate/land 的值为 0 —— 所以在 adapter 这一层就把语义定死。
    const gap =
      gapRaw === null || gapRaw === undefined
        ? 0
        : requireNumber(gapRaw, `frames[${id}].contactPoints.airborneGap`, batch);
    const supportRaw = file.contactPoints?.support?.centerX;
    frames[id] = {
      id,
      facing,
      sourceFile: requireString(file.file, 'frames[].file', batch),
      inkNative: ink,
      anchorNative: anchor.byFacing[String(facing)],
      airborneGapNative: gap,
      supportFootX: supportRaw === undefined ? null : requireNumber(supportRaw, `frames[${id}].contactPoints.support.centerX`, batch),
    };
    ordered.push(frames[id]);
  }
  const timing = FRAME_TIMING[batch];
  if (!timing) throw new PoseAdapterError(`没有为批次 ${batch} 定义帧时长（FRAME_TIMING 缺项）`, batch);
  /**
   * 取某片段的帧时长并校验（**必须为正的有限数**：`0` 会让推进逻辑停在原地，表现成"假动画"）。
   *
   * @param {string} clipId 片段 id（`cycle` / `exit` / `once`）
   * @returns {number} 帧时长（毫秒）
   */
  const frameMsOf = (clipId) => {
    const ms = timing[clipId];
    if (typeof ms !== 'number' || !Number.isFinite(ms) || !(ms > 0)) {
      throw new PoseAdapterError(
        `FRAME_TIMING.${batch}.${clipId} 必须是正的有限数，实际为 ${JSON.stringify(ms)}`,
        batch,
      );
    }
    return ms;
  };
  const plan = NESTED_CLIP_PLANS[batch] ?? null;
  /** 导出的帧表（方案批次会剔除 `dropped` 的帧 ⇒ 不转码、不落盘 ⇒ 不会变成 G-P4 孤儿帧）。 */
  let exportFrames = frames;
  /** 该批的片段列表。 */
  let clips;
  if (plan === null) {
    // 单片段批次（walk / run / jump）：整批帧按 manifest 顺序进同一条片段，再按 facing 分组
    const ids = Object.keys(timing);
    if (ids.length !== 1) {
      throw new PoseAdapterError(
        `frames-nested-v3 单片段路径期望 FRAME_TIMING 只有一个键，实际 ${ids.join(',')}：` +
          '多片段批次必须在 NESTED_CLIP_PLANS 里显式登记"哪几帧进哪条片段"',
        batch,
      );
    }
    const clipId = ids[0];
    const loop = batch === 'walk' || batch === 'run';
    const onEnd = batch === 'jump' ? 'return-stand' : 'hold-last';
    clips = buildClips(clipId, ordered, loop, frameMsOf(clipId), loop ? undefined : onEnd);
  } else {
    /** 已被某条片段引用的帧 id（顺序 = 计划里的出现顺序，保证导出确定性）。 */
    const referenced = new Set();
    const planned = [];
    for (const clip of plan.clips) {
      const clipFrames = clip.frames.map((id) => {
        const frame = frames[id];
        if (frame === undefined) {
          throw new PoseAdapterError(
            `NESTED_CLIP_PLANS.${batch} 的片段 ${clip.id} 引用了 manifest 里没有的帧 ${id}`,
            batch,
          );
        }
        if (referenced.has(id)) {
          throw new PoseAdapterError(`帧 ${id} 被多个片段同时引用：同一张画不能既在循环里又做起身`, batch);
        }
        referenced.add(id);
        return frame;
      });
      planned.push(
        ...buildClips(clip.id, clipFrames, clip.loop, frameMsOf(clip.id), clip.onEnd === null ? undefined : clip.onEnd),
      );
    }
    const droppedIds = new Set(plan.dropped.map((item) => item.id));
    const staleDropped = [...droppedIds].filter((id) => frames[id] === undefined);
    if (staleDropped.length > 0) {
      throw new PoseAdapterError(
        `NESTED_CLIP_PLANS.${batch}.dropped 登记的帧 ${staleDropped.join('、')} 在 manifest 里不存在：` +
          '配置过期了，删掉这一项（否则这张表会慢慢与真数据脱节）',
        batch,
      );
    }
    const conflicting = [...droppedIds].filter((id) => referenced.has(id));
    if (conflicting.length > 0) {
      throw new PoseAdapterError(`帧 ${conflicting.join('、')} 既在片段里又被登记为 dropped：两处自相矛盾`, batch);
    }
    const unplanned = ordered.map((frame) => frame.id).filter((id) => !referenced.has(id) && !droppedIds.has(id));
    if (unplanned.length > 0) {
      throw new PoseAdapterError(
        `帧 ${unplanned.join('、')} 既不在任何片段里，也没登记到 dropped：新增帧必须显式决定"播"还是"不播"` +
          '（静默丢弃 = 美术的活永远没人看见；静默保留 = G-P4 孤儿帧）',
        batch,
      );
    }
    exportFrames = {};
    for (const id of referenced) exportFrames[id] = frames[id];
    clips = planned;
  }
  return {
    posture: batch,
    assetId: requireString(manifest.assetId, 'assetId', batch),
    status: requireString(manifest.status, 'status', batch),
    masterScale: factor,
    canvas: { width: requireNumber(canvas.width, 'canvas.width', batch), height: requireNumber(canvas.height, 'canvas.height', batch) },
    nativeCanvas: { width: nativeWidth, height: requireNumber(nativeCanvas.height, 'nativeSourceCanvas.height', batch) },
    bodyAnchor: {
      byFacing: anchor.byFacing,
      byFacingSource: anchor.byFacingSource,
      spreadNative: anchor.spreadNative,
      maxDeviationNative: anchor.maxDeviationNative,
    },
    frames: exportFrames,
    clips,
    consumedKeys: ['canvas', 'nativeSourceCanvas', 'masterScale', 'bodyAnchor.x', 'bodyAnchor.y', 'bodyAnchor.byFacing', 'frames[].id', 'frames[].facing', 'frames[].file', 'frames[].master.bbox', 'frames[].native.bbox', 'frames[].contactPoints.airborneGap', 'frames[].contactPoints.support.centerX'],
    aliasesResolved: [],
    warnings: anchor.warnings,
  };
}

/**
 * 按批次跑对应的 adapter，并**核对 `BATCH_SPECS` 的登记**（结构漂移即硬失败）。
 *
 * @param {Record<string, unknown>} manifest 美术 manifest
 * @param {{posture: string, adapter: string}} spec 登记项
 * @param {{repoRoot?: string}} [options] 选项（`legacy-v1` 的补充时序真源要定位仓库根）
 * @returns {Record<string, unknown>} 归一后的批次草稿
 */
export function adaptBatch(manifest, spec, options = {}) {
  const batch = spec.posture;
  const detected = detectAdapter(manifest, batch);
  if (detected !== spec.adapter) {
    throw new PoseAdapterError(
      `结构识别结果是 ${detected}，但 BATCH_SPECS 登记的是 ${spec.adapter}：manifest 结构漂移了，` +
        '必须显式确认后改登记（不许按"能跑就行"放行）',
      batch,
    );
  }
  const declaredBatch = manifest.batch;
  if (declaredBatch !== undefined && declaredBatch !== batch) {
    throw new PoseAdapterError(`manifest.batch=${String(declaredBatch)} 与目录名 ${batch} 不一致`, batch);
  }
  if (spec.adapter === 'legacy-v1') return adaptLegacyV1(manifest, batch, options);
  if (spec.adapter === 'files-sequences-v2') return adaptFilesSequencesV2(manifest, batch);
  return adaptFramesNestedV3(manifest, batch);
}

/**
 * 计算源 manifest 的 sha256（漂移检测的锚）。
 *
 * @param {string} absolutePath manifest 绝对路径
 * @returns {string} 小写十六进制 sha256
 */
export function sha256OfFile(absolutePath) {
  return createHash('sha256').update(readFileSync(absolutePath)).digest('hex');
}

/**
 * 读入并归一化全部批次。
 *
 * <p>返回**草稿**（还没有 webp 文件信息），由 `build-pet-poses.mjs` 决定哪些要转码、
 * 哪些只记降级原因。`missing` 里的批次不算错误（美术未交付是合法中间态），
 * 但 `problems`（结构漂移、字段缺失）必须让构建红。</p>
 *
 * @param {object} [options] 选项
 * @param {string} options.repoRoot 仓库根（绝对路径）
 * @param {string[]} [options.accepted] 可播清单（默认 {@link ACCEPTED_BATCHES}）
 * @param {(message: string) => void} [options.log] 日志出口
 * @returns {{drafts: Record<string, Record<string, unknown>>, deferred: Array<{posture:string, reason:string, status:string|null, warnings:string[]}>, missing: string[], problems: string[]}}
 *   归一结果
 */
export function adaptAll(options = {}) {
  const log = typeof options.log === 'function' ? options.log : () => {};
  const accepted = Array.isArray(options.accepted) ? options.accepted : [...ACCEPTED_BATCHES];
  const repoRoot = requireString(options.repoRoot, 'adaptAll.repoRoot', 'adaptAll');
  const drafts = {};
  const deferred = [];
  const missing = [];
  const problems = [];
  for (const spec of BATCH_SPECS) {
    const dir = resolve(repoRoot, SOURCE_ROOT, spec.posture);
    const manifestPath = resolve(dir, 'manifest.json');
    if (!existsSync(manifestPath)) {
      missing.push(spec.posture);
      log(`[pet-poses] 跳过 ${spec.posture}：${manifestPath} 不存在（资产未交付）`);
      continue;
    }
    try {
      const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
      const draft = adaptBatch(manifest, spec, { repoRoot });
      draft.provenance = {
        adapter: spec.adapter,
        manifestSha256: sha256OfFile(manifestPath),
        consumedKeys: draft.consumedKeys,
        aliasesResolved: draft.aliasesResolved,
      };
      if (accepted.includes(spec.posture)) {
        drafts[spec.posture] = draft;
        for (const warning of draft.warnings ?? []) log(`[pet-poses] 注意 ${spec.posture}：${warning}`);
      } else {
        deferred.push({
          posture: spec.posture,
          reason: DEFERRED_REASONS[spec.posture] ?? '未登记 accepted',
          status: draft.status,
          warnings: draft.warnings ?? [],
        });
        log(`[pet-poses] ${spec.posture} 暂不导出（deferred）：${DEFERRED_REASONS[spec.posture] ?? '未登记 accepted'}`);
      }
    } catch (err) {
      const message = err instanceof PoseAdapterError ? err.message : `${spec.posture}: ${(err && err.message) || err}`;
      problems.push(message);
      log(`[pet-poses] 失败 ${message}`);
    }
  }
  problems.push(...detectUnregisteredBatches(repoRoot, log));
  return { drafts, deferred, missing, problems };
}

/**
 * 找出源目录里**未在 {@link BATCH_SPECS} 登记**的批次目录（QA 盲区 B-5）。
 *
 * <p><b>守的是什么：</b>美术新交一批资产（`plugins/desktop-pet/art/poses/<new>/manifest.json`）时，
 * 如果构建只遍历 `BATCH_SPECS`，那批会被**静默忽略**——构建成功、`--check` 成功、
 * 运行时空清单，于是"美术交了、工程说没收到"这种扯皮又出现一次。所以这里反向扫目录：
 * 只要 `poses/` 下出现未登记的子目录，就报问题让构建红。</p>
 *
 * <p>为什么算 `problems` 而不是 `warnings`：这不是"可以用但要注意"的降级
 * （不登记 ⇒ 永远不进清单），必须有人去 `BATCH_SPECS` 补一行登记或删掉目录。</p>
 *
 * @param {string} repoRoot 仓库根
 * @param {(message: string) => void} log 日志出口
 * @returns {string[]} 问题列表（每个未登记目录一条）
 */
function detectUnregisteredBatches(repoRoot, log) {
  const problems = [];
  const posesRoot = resolve(repoRoot, SOURCE_ROOT);
  if (!existsSync(posesRoot)) return problems;
  const registered = new Set(BATCH_SPECS.map((spec) => spec.posture));
  let entries;
  try {
    entries = readdirSync(posesRoot, { withFileTypes: true });
  } catch (err) {
    return [`[pet-poses] 无法枚举源目录 ${posesRoot}：${(err && err.message) || err}`];
  }
  for (const entry of entries) {
    if (!entry.isDirectory()) continue;
    if (registered.has(entry.name)) continue;
    const hasManifest = existsSync(resolve(posesRoot, entry.name, 'manifest.json'));
    const message =
      `[pet-poses] 源目录 ${SOURCE_ROOT}/${entry.name} 是未登记批次` +
      `（${hasManifest ? '有 manifest.json 但 BATCH_SPECS 里没有该姿态' : '没有 manifest.json，也不是已知姿态'}）：` +
      '新批次必须先在 scripts/pet-pose-adapters.mjs 的 BATCH_SPECS 里登记 adapter，' +
      '否则资产永远进不了 pet-poses.json（构建成功但运行时空清单）';
    problems.push(message);
    log(message);
  }
  return problems;
}
