<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, ref, useCssModule, watch} from 'vue';
import type {PreviewPanelActions} from './contract';
import {getFileName, is3DModelPath, SUPPORTED_3D_EXTENSIONS, useHostContext} from './host';
import LxSelect from './lxSelect';
import {ModelEngine, type EngineSnapshot} from './modelEngine';

const props = defineProps<{
  readonly tabKey: string;
  readonly pluginTabId?: string;
  readonly filePath?: string;
  readonly sessionId: string | number | null;
  readonly actions?: PreviewPanelActions;
  readonly active: boolean;
  readonly isDark: boolean;
}>();

const ctx = useHostContext();
const cssModule = useCssModule();
const canvasHostRef = ref<HTMLElement | null>(null);
const fileInputRef = ref<HTMLInputElement | null>(null);

const loading = ref(false);
const errorText = ref('');
const statusText = ref('');
const fileName = ref(props.filePath ? getFileName(props.filePath) : '');
const nodesOpen = ref(false);
const draggingOver = ref(false);

const snapshot = ref<EngineSnapshot>({
  hasModel: false,
  stats: null,
  nodes: [],
  wireframe: false,
  showGrid: true,
  animation: {names: [], activeIndex: 0, playing: false},
});

let engine: ModelEngine | null = null;
let loadedSourceKey = '';
let statusTimer: number | null = null;

const acceptAttr = SUPPORTED_3D_EXTENSIONS.join(',');

const statsSummary = computed(() => {
  const s = snapshot.value.stats;
  if (!s) return '';
  return `${s.triangles.toLocaleString()} 三角面 · ${s.vertices.toLocaleString()} 顶点 · ${s.sizeX} × ${s.sizeY} × ${s.sizeZ}`;
});

const animationOptions = computed(() =>
  snapshot.value.animation.names.map((label, value) => ({value, label})),
);

function onSelectAnimationClip(value: string | number): void {
  engine?.selectAnimationClip(Number(value));
}

function toggleWireframe(): void {
  engine?.setWireframe(!snapshot.value.wireframe);
}

function toggleGrid(): void {
  engine?.setShowGrid(!snapshot.value.showGrid);
}

function resetCamera(): void {
  engine?.fitCameraToModel();
}

function toggleAnimation(): void {
  engine?.toggleAnimation();
}

function toggleNodeVisibility(uuid: string): void {
  engine?.toggleNodeVisibility(uuid);
}

function showStatus(msg: string): void {
  statusText.value = msg;
  if (statusTimer !== null) window.clearTimeout(statusTimer);
  statusTimer = window.setTimeout(() => {
    statusText.value = '';
    statusTimer = null;
  }, 2400);
}

async function loadModelBytes(bytes: Uint8Array, name: string): Promise<void> {
  if (!engine) return;
  loading.value = true;
  errorText.value = '';
  try {
    await engine.loadFromBytes(bytes, name);
    fileName.value = name;
    if (props.pluginTabId) {
      ctx.previewTabs.update(props.pluginTabId, {title: name});
    }
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '加载 3D 模型失败';
  } finally {
    loading.value = false;
  }
}

async function loadFromWorkspacePath(path: string): Promise<void> {
  const sourceKey = `${props.sessionId ?? ''}|${path}`;
  if (!path || sourceKey === loadedSourceKey) return;
  if (!ctx.workspace?.readBinaryFile) {
    errorText.value = '当前环境不支持直接读取工作区二进制文件，可拖拽或点击「打开」加载本地模型。';
    return;
  }
  loadedSourceKey = sourceKey;
  loading.value = true;
  errorText.value = '';
  try {
    const res = await ctx.workspace.readBinaryFile({sessionId: props.sessionId, path});
    await loadModelBytes(res.bytes, res.name || getFileName(path));
  } catch (err) {
    loadedSourceKey = '';
    errorText.value = err instanceof Error ? err.message : '读取工作区模型文件失败';
    loading.value = false;
  }
}

async function loadFromBrowserFile(file: File): Promise<void> {
  if (!is3DModelPath(file.name)) {
    errorText.value = `不支持的文件类型：${file.name}（支持 ${SUPPORTED_3D_EXTENSIONS.join(' / ')}）`;
    return;
  }
  const buf = await file.arrayBuffer();
  loadedSourceKey = `local:${file.name}:${file.size}:${file.lastModified}`;
  await loadModelBytes(new Uint8Array(buf), file.name);
}

function triggerFilePicker(): void {
  fileInputRef.value?.click();
}

function onFileInputChange(event: Event): void {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (file) void loadFromBrowserFile(file);
}

function onDragOver(event: DragEvent): void {
  event.preventDefault();
  draggingOver.value = true;
}

function onDragLeave(): void {
  draggingOver.value = false;
}

function onDrop(event: DragEvent): void {
  event.preventDefault();
  draggingOver.value = false;
  const file = event.dataTransfer?.files?.[0];
  if (file) void loadFromBrowserFile(file);
}

async function handleSendScreenshot(): Promise<void> {
  if (!engine || !snapshot.value.hasModel || !props.actions?.sendToChat) return;
  try {
    const blob = await engine.capturePngBlob();
    const baseName = (fileName.value || 'model').replace(/\.[^.]+$/, '');
    const file = new File([blob], `${baseName}-viewport.png`, {type: 'image/png'});
    props.actions.sendToChat({
      prompt: `请查看这个 3D 模型当前视口截图（${fileName.value || '未命名模型'}）`,
      files: [file],
    });
    showStatus('已将当前视口截图发送到对话框');
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '视口截图失败';
  }
}

function handleKeydown(event: KeyboardEvent): void {
  if (!props.active || !engine || !snapshot.value.hasModel) return;
  const tag = (event.target as HTMLElement | null)?.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
  if (event.metaKey || event.ctrlKey || event.altKey) return;
  if (event.key.toLowerCase() === 'f') {
    engine.fitCameraToModel();
  }
}

onMounted(() => {
  if (canvasHostRef.value) {
    engine = new ModelEngine(canvasHostRef.value, props.isDark, next => {
      snapshot.value = next;
    });
  }
  window.addEventListener('keydown', handleKeydown);
  if (props.filePath) {
    void loadFromWorkspacePath(props.filePath);
  }
});

watch(
  () => props.isDark,
  dark => engine?.setTheme(dark),
);

watch(
  () => props.active,
  active => {
    if (active) {
      window.requestAnimationFrame(() => engine?.handleResize());
    }
  },
);

watch(
  () => [props.filePath, props.sessionId] as const,
  ([nextPath]) => {
    if (nextPath) void loadFromWorkspacePath(nextPath);
  },
);

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown);
  if (statusTimer !== null) window.clearTimeout(statusTimer);
  engine?.dispose();
  engine = null;
});
</script>

<template>
  <div
    :class="[$style.root, props.isDark ? $style.dark : $style.light]"
    @dragover="onDragOver"
    @dragleave="onDragLeave"
    @drop="onDrop"
  >
    <input
      ref="fileInputRef"
      type="file"
      :accept="acceptAttr"
      :class="$style.hiddenInput"
      @change="onFileInputChange"
    />

    <div :class="$style.toolbar">
      <div :class="$style.group">
        <button type="button" :class="$style.btn" title="打开本地 3D 模型" @click="triggerFilePicker">
          打开
        </button>
      </div>

      <div :class="$style.group">
        <button
          type="button"
          :class="[$style.btn, snapshot.wireframe && $style.active]"
          :disabled="!snapshot.hasModel"
          title="切换线框模式"
          @click="toggleWireframe"
        >
          线框
        </button>
        <button
          type="button"
          :class="[$style.btn, snapshot.showGrid && $style.active]"
          title="显示/隐藏网格"
          @click="toggleGrid"
        >
          网格
        </button>
        <button
          type="button"
          :class="$style.btn"
          :disabled="!snapshot.hasModel"
          title="重置视角 (F)"
          @click="resetCamera"
        >
          复位
        </button>
        <button
          type="button"
          :class="[$style.btn, nodesOpen && $style.active]"
          :disabled="!snapshot.hasModel"
          title="显示/隐藏模型节点结构"
          @click="nodesOpen = !nodesOpen"
        >
          节点
        </button>
        <template v-if="props.actions?.sendToChat">
          <span :class="$style.divider" />
          <button
            type="button"
            :class="$style.btn"
            :disabled="!snapshot.hasModel"
            title="截取当前视口并发送到对话框"
            @click="handleSendScreenshot"
          >
            截图提问
          </button>
        </template>
      </div>
    </div>

    <div :class="$style.body">
      <div :class="$style.stage">
        <div ref="canvasHostRef" :class="$style.canvasHost" />

        <div v-if="!snapshot.hasModel && !loading" :class="$style.emptyOverlay">
          <div :class="$style.emptyCard">
            <div :class="$style.emptyTitle">拖入 3D 模型或点击打开</div>
            <div :class="$style.emptyDesc">支持 GLB、GLTF、FBX、OBJ、STL，支持旋转缩放、线框查看与动画播放</div>
            <button type="button" :class="$style.primaryBtn" @click="triggerFilePicker">
              选择模型文件
            </button>
          </div>
        </div>

        <div v-if="loading" :class="$style.centerBadge">正在解析 3D 模型…</div>
        <div v-if="draggingOver" :class="$style.dropOverlay">松开以加载 3D 模型</div>

        <div v-if="errorText" :class="$style.errorBanner">
          <span>{{ errorText }}</span>
          <button type="button" :class="$style.bannerClose" @click="errorText = ''">×</button>
        </div>

        <div v-if="statusText" :class="$style.statusToast">{{ statusText }}</div>

        <div v-if="snapshot.animation.names.length > 0" :class="$style.animBar">
          <button type="button" :class="$style.btn" @click="toggleAnimation">
            {{ snapshot.animation.playing ? '暂停' : '播放' }}
          </button>
          <LxSelect
            :model-value="snapshot.animation.activeIndex"
            :options="animationOptions"
            variant="popup"
            size="sm"
            placement="top"
            panel-width="content"
            :trigger-class="cssModule.animSelectTrigger"
            :is-dark="props.isDark"
            label="选择动画片段"
            @update:model-value="onSelectAnimationClip"
          />
        </div>

        <div v-if="snapshot.hasModel && statsSummary" :class="$style.statsBar">
          <span>{{ fileName }}</span>
          <span :class="$style.statsMuted">{{ statsSummary }}</span>
        </div>
      </div>

      <aside v-if="nodesOpen && snapshot.hasModel" :class="$style.inspector">
        <div :class="$style.section">
          <div :class="$style.sectionTitle">场景节点（{{ snapshot.nodes.length }}）</div>
          <div :class="$style.nodeList">
            <div
              v-for="node in snapshot.nodes"
              :key="node.uuid"
              :class="$style.nodeRow"
              :style="{paddingLeft: `${8 + Math.min(node.depth, 6) * 12}px`}"
            >
              <span :class="$style.nodeName" :title="node.name">{{ node.name }}</span>
              <button
                type="button"
                :class="[$style.visBtn, !node.visible && $style.visOff]"
                :title="node.visible ? '隐藏节点' : '显示节点'"
                @click="toggleNodeVisibility(node.uuid)"
              >
                {{ node.visible ? '显' : '隐' }}
              </button>
            </div>
          </div>
        </div>
      </aside>
    </div>
  </div>
</template>

<style module>
.root {
  position: relative;
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  min-height: 0;
  overflow: hidden;
  font-size: var(--lx-font-size-sm, 12px);
}

.dark {
  background: #16171a;
  color: #e4e4e7;
}

.light {
  background: #f4f5f7;
  color: #18181b;
}

.hiddenInput {
  display: none;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px;
  padding: 6px 10px;
  border-bottom: 1px solid var(--file-line, rgba(128, 128, 128, 0.2));
  background: var(--lx-bg-surface, transparent);
  flex-shrink: 0;
}

.group {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

.divider {
  width: 1px;
  height: 14px;
  background: var(--file-line, rgba(128, 128, 128, 0.25));
  margin: 0 2px;
}

.btn {
  padding: 3px 8px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font-size: var(--lx-font-size-xs, 11px);
  line-height: 1.4;
  cursor: pointer;
  transition: background-color 120ms ease, border-color 120ms ease;
}

.btn:hover:not(:disabled) {
  background: rgba(128, 128, 128, 0.14);
}

.btn:disabled {
  opacity: 0.4;
  cursor: default;
}

.active {
  background: rgba(255, 255, 255, 0.12);
  border-color: rgba(255, 255, 255, 0.22);
  font-weight: 500;
}

.light .active {
  background: rgba(24, 24, 27, 0.08);
  border-color: rgba(24, 24, 27, 0.18);
}

.body {
  position: relative;
  display: flex;
  flex: 1;
  min-height: 0;
}

.stage {
  position: relative;
  flex: 1;
  min-width: 0;
  min-height: 0;
}

.canvasHost {
  width: 100%;
  height: 100%;
}

.emptyOverlay {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  pointer-events: none;
}

.emptyCard {
  pointer-events: auto;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  max-width: 340px;
  padding: 20px 24px;
  border: 1px dashed var(--file-line, rgba(128, 128, 128, 0.35));
  border-radius: 12px;
  background: rgba(24, 24, 27, 0.65);
  text-align: center;
}

.light .emptyCard {
  background: rgba(255, 255, 255, 0.88);
}

.emptyTitle {
  font-size: var(--lx-font-size-md, 13px);
  font-weight: 500;
}

.emptyDesc {
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, #8e8e93);
  line-height: 1.5;
}

.primaryBtn {
  margin-top: 4px;
  padding: 6px 14px;
  border: 1px solid rgba(255, 255, 255, 0.22);
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.08);
  color: inherit;
  font-size: var(--lx-font-size-xs, 12px);
  cursor: pointer;
  transition: background-color 120ms ease, border-color 120ms ease;
}

.primaryBtn:hover {
  background: rgba(255, 255, 255, 0.14);
}

.light .primaryBtn {
  border-color: rgba(24, 24, 27, 0.18);
  background: rgba(24, 24, 27, 0.05);
}

.light .primaryBtn:hover {
  background: rgba(24, 24, 27, 0.1);
}

.centerBadge {
  position: absolute;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  padding: 6px 12px;
  border-radius: 8px;
  background: rgba(20, 20, 24, 0.82);
  color: #f4f4f5;
  font-size: var(--lx-font-size-xs, 12px);
}

.dropOverlay {
  position: absolute;
  inset: 10px;
  display: grid;
  place-items: center;
  border: 1.5px dashed rgba(161, 161, 170, 0.7);
  border-radius: 10px;
  background: rgba(113, 113, 122, 0.12);
  font-size: var(--lx-font-size-md, 13px);
  font-weight: 500;
  pointer-events: none;
}

.errorBanner {
  position: absolute;
  top: 10px;
  left: 10px;
  right: 10px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 12px;
  border-radius: 8px;
  background: rgba(220, 38, 38, 0.9);
  color: #ffffff;
  font-size: var(--lx-font-size-xs, 12px);
}

.bannerClose {
  border: none;
  background: transparent;
  color: inherit;
  font-size: 15px;
  cursor: pointer;
}

.statusToast {
  position: absolute;
  top: 10px;
  right: 10px;
  padding: 5px 10px;
  border-radius: 6px;
  background: rgba(24, 24, 27, 0.82);
  color: #f4f4f5;
  font-size: var(--lx-font-size-xs, 11px);
}

.animBar {
  position: absolute;
  left: 10px;
  bottom: 34px;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 4px 8px;
  border-radius: 8px;
  background: rgba(24, 24, 27, 0.72);
  border: 1px solid rgba(255, 255, 255, 0.08);
}

.light .animBar {
  background: rgba(255, 255, 255, 0.86);
  border-color: rgba(0, 0, 0, 0.08);
}

.animSelectTrigger {
  max-width: 180px;
  min-height: 22px;
  padding: 2px 6px;
  font-size: var(--lx-font-size-xs, 11px);
}

.statsBar {
  position: absolute;
  left: 10px;
  bottom: 8px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 3px 8px;
  border-radius: 6px;
  background: rgba(24, 24, 27, 0.65);
  font-size: var(--lx-font-size-xs, 11px);
  pointer-events: none;
}

.light .statsBar {
  background: rgba(255, 255, 255, 0.8);
}

.statsMuted {
  color: var(--file-muted, #9ca3af);
}

.inspector {
  width: 220px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  border-left: 1px solid var(--file-line, rgba(128, 128, 128, 0.2));
  background: var(--lx-bg-surface, rgba(24, 24, 27, 0.4));
  overflow-y: auto;
}

.light .inspector {
  background: rgba(255, 255, 255, 0.72);
}

.section {
  padding: 10px;
}

.sectionTitle {
  font-size: var(--lx-font-size-xs, 11px);
  font-weight: 600;
  color: var(--file-muted, #9ca3af);
  margin-bottom: 6px;
}

.nodeList {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.nodeRow {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding: 4px 6px;
  border-radius: 6px;
}

.nodeRow:hover {
  background: rgba(128, 128, 128, 0.1);
}

.nodeName {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-xs, 11px);
}

.visBtn {
  flex-shrink: 0;
  padding: 1px 5px;
  border: 1px solid var(--file-line, rgba(128, 128, 128, 0.25));
  border-radius: 4px;
  background: transparent;
  color: inherit;
  font-size: 10px;
  cursor: pointer;
}

.visOff {
  opacity: 0.45;
}
</style>
