<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, ref, shallowRef, watch} from 'vue';
import type {PreviewPanelActions} from './contract';
import {getFileName, is3DModelPath, SUPPORTED_3D_EXTENSIONS, useHostContext} from './host';
import {t} from './i18n';
import {ModelEngine, type EditToolMode, type EngineSnapshot} from './modelEngine';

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
const canvasHostRef = ref<HTMLElement | null>(null);
const fileInputRef = ref<HTMLInputElement | null>(null);

const loading = ref(false);
const errorText = ref('');
const statusText = ref('');
const fileName = ref(props.filePath ? getFileName(props.filePath) : '');
const inspectorOpen = ref(false);
const draggingOver = ref(false);

const snapshot = ref<EngineSnapshot>({
  hasModel: false,
  stats: null,
  nodes: [],
  selectedUuid: null,
  selectedName: '',
  material: null,
  toolMode: 'select',
  wireframe: false,
  showGrid: true,
  canUndo: false,
  canRedo: false,
  animation: {names: [], activeIndex: 0, playing: false},
});

const engine = shallowRef<ModelEngine | null>(null);
let loadedSourceKey = '';
let statusTimer: number | null = null;

const acceptAttr = SUPPORTED_3D_EXTENSIONS.join(',');

const statsSummary = computed(() => {
  const s = snapshot.value.stats;
  if (!s) return '';
  return `${s.triangles.toLocaleString()} 三角面 · ${s.vertices.toLocaleString()} 顶点 · ${s.sizeX} × ${s.sizeY} × ${s.sizeZ}`;
});

function showStatus(msg: string): void {
  statusText.value = msg;
  if (statusTimer !== null) window.clearTimeout(statusTimer);
  statusTimer = window.setTimeout(() => {
    statusText.value = '';
    statusTimer = null;
  }, 2400);
}

async function loadModelBytes(bytes: Uint8Array, name: string): Promise<void> {
  const current = engine.value;
  if (!current) return;
  loading.value = true;
  errorText.value = '';
  try {
    await current.loadFromBytes(bytes, name);
    fileName.value = name;
    if (props.pluginTabId) {
      ctx.previewTabs.update(props.pluginTabId, {title: name});
    }
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : t('model3dPlugin.viewer.readFailed');
  } finally {
    loading.value = false;
  }
}

async function loadFromWorkspacePath(path: string): Promise<void> {
  const sourceKey = `${props.sessionId ?? ''}|${path}`;
  if (!path || sourceKey === loadedSourceKey) return;
  if (!ctx.workspace?.readBinaryFile) {
    errorText.value = t('model3dPlugin.viewer.workspaceUnsupported');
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
    errorText.value = err instanceof Error ? err.message : t('model3dPlugin.viewer.readWorkspaceFailed');
    loading.value = false;
  }
}

async function loadFromBrowserFile(file: File): Promise<void> {
  if (!is3DModelPath(file.name)) {
    errorText.value = t('model3dPlugin.viewer.unsupportedType', {
      name: file.name,
      exts: SUPPORTED_3D_EXTENSIONS.join(' / '),
    });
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

function setTool(mode: EditToolMode): void {
  engine.value?.setToolMode(mode);
}

function onColorInput(event: Event): void {
  const value = (event.target as HTMLInputElement).value;
  engine.value?.previewMaterialPatch({color: value});
}

function onRangeInput(field: 'metalness' | 'roughness' | 'opacity', event: Event): void {
  const value = Number((event.target as HTMLInputElement).value);
  engine.value?.previewMaterialPatch({[field]: value});
}

async function handleExportGlb(): Promise<void> {
  const current = engine.value;
  if (!current || !snapshot.value.hasModel) return;
  const baseName = (fileName.value || 'model').replace(/\.[^.]+$/, '');
  const suggestedName = `${baseName}.glb`;
  try {
    const blob = await current.exportGlb();
    // 保存走宿主受控通道：桌面端弹系统对话框，插件不得自己用 `<a download>`
    const saved = await ctx.system.saveFile(blob, suggestedName, 'model');
    if (saved.outcome === 'saved') showStatus(t('model3dPlugin.viewer.exported', {name: suggestedName}));
    else if (saved.outcome === 'failed') errorText.value = saved.error || t('model3dPlugin.viewer.exportFailed');
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : t('model3dPlugin.viewer.exportFailed');
  }
}

async function handleSendScreenshot(): Promise<void> {
  const current = engine.value;
  if (!current || !snapshot.value.hasModel || !props.actions?.sendToChat) return;
  try {
    const blob = await current.capturePngBlob();
    const baseName = (fileName.value || 'model').replace(/\.[^.]+$/, '');
    const file = new File([blob], `${baseName}-viewport.png`, {type: 'image/png'});
    props.actions.sendToChat({
      prompt: t('model3dPlugin.viewer.screenshotPrompt', {
        name: fileName.value || t('model3dPlugin.viewer.untitled'),
      }),
      files: [file],
    });
    showStatus(t('model3dPlugin.viewer.screenshotSent'));
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : t('model3dPlugin.viewer.screenshotFailed');
  }
}

function handleKeydown(event: KeyboardEvent): void {
  const current = engine.value;
  if (!props.active || !current || !snapshot.value.hasModel) return;
  const target = event.target as HTMLElement | null;
  // 焦点在可编辑区域（含 contenteditable 富文本）时一律让键盘给输入，不去抢撤销与工具键
  if (target?.isContentEditable) return;
  const tag = target?.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;

  const mod = event.metaKey || event.ctrlKey;
  const key = event.key.toLowerCase();
  if (mod && key === 'z') {
    event.preventDefault();
    if (event.shiftKey) current.redo();
    else current.undo();
    return;
  }
  if (mod && key === 'y') {
    event.preventDefault();
    current.redo();
    return;
  }
  if (mod || event.altKey) return;
  if (key === 'q') setTool('select');
  else if (key === 'w') setTool('translate');
  else if (key === 'e') setTool('rotate');
  else if (key === 'r') setTool('scale');
  else if (key === 'f') current.fitCameraToModel();
}

onMounted(() => {
  if (canvasHostRef.value) {
    engine.value = new ModelEngine(canvasHostRef.value, props.isDark, next => {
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
  dark => engine.value?.setTheme(dark),
);

watch(
  () => props.active,
  active => {
    if (active) {
      window.requestAnimationFrame(() => engine.value?.handleResize());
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
  engine.value?.dispose();
  engine.value = null;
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
        <button type="button" :class="$style.btn" :title="t('model3dPlugin.viewer.openTitle')" @click="triggerFilePicker">
          {{ t('model3dPlugin.viewer.open') }}
        </button>
        <span :class="$style.divider" />
        <button
          type="button"
          :class="[$style.btn, snapshot.toolMode === 'select' && $style.active]"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.selectTitle')"
          @click="setTool('select')"
        >
          {{ t('model3dPlugin.viewer.select') }}
        </button>
        <button
          type="button"
          :class="[$style.btn, snapshot.toolMode === 'translate' && $style.active]"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.translateTitle')"
          @click="setTool('translate')"
        >
          {{ t('model3dPlugin.viewer.translate') }}
        </button>
        <button
          type="button"
          :class="[$style.btn, snapshot.toolMode === 'rotate' && $style.active]"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.rotateTitle')"
          @click="setTool('rotate')"
        >
          {{ t('model3dPlugin.viewer.rotate') }}
        </button>
        <button
          type="button"
          :class="[$style.btn, snapshot.toolMode === 'scale' && $style.active]"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.scaleTitle')"
          @click="setTool('scale')"
        >
          {{ t('model3dPlugin.viewer.scale') }}
        </button>
        <span :class="$style.divider" />
        <button
          type="button"
          :class="$style.btn"
          :disabled="!snapshot.canUndo"
          :title="t('model3dPlugin.viewer.undoTitle')"
          @click="engine?.undo()"
        >
          {{ t('model3dPlugin.viewer.undo') }}
        </button>
        <button
          type="button"
          :class="$style.btn"
          :disabled="!snapshot.canRedo"
          :title="t('model3dPlugin.viewer.redoTitle')"
          @click="engine?.redo()"
        >
          {{ t('model3dPlugin.viewer.redo') }}
        </button>
      </div>

      <div :class="$style.group">
        <button
          type="button"
          :class="[$style.btn, snapshot.wireframe && $style.active]"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.wireframeTitle')"
          @click="engine?.setWireframe(!snapshot.wireframe)"
        >
          {{ t('model3dPlugin.viewer.wireframe') }}
        </button>
        <button
          type="button"
          :class="[$style.btn, snapshot.showGrid && $style.active]"
          :title="t('model3dPlugin.viewer.gridTitle')"
          @click="engine?.setShowGrid(!snapshot.showGrid)"
        >
          {{ t('model3dPlugin.viewer.grid') }}
        </button>
        <button
          type="button"
          :class="$style.btn"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.resetViewTitle')"
          @click="engine?.fitCameraToModel()"
        >
          {{ t('model3dPlugin.viewer.resetView') }}
        </button>
        <button
          type="button"
          :class="[$style.btn, inspectorOpen && $style.active]"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.inspectorTitle')"
          @click="inspectorOpen = !inspectorOpen"
        >
          {{ t('model3dPlugin.viewer.inspector') }}
        </button>
        <span :class="$style.divider" />
        <button
          v-if="props.actions?.sendToChat"
          type="button"
          :class="$style.btn"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.askScreenshotTitle')"
          @click="handleSendScreenshot"
        >
          {{ t('model3dPlugin.viewer.askScreenshot') }}
        </button>
        <button
          type="button"
          :class="$style.btn"
          :disabled="!snapshot.hasModel"
          :title="t('model3dPlugin.viewer.exportGlbTitle')"
          @click="handleExportGlb"
        >
          {{ t('model3dPlugin.viewer.exportGlb') }}
        </button>
      </div>
    </div>

    <div :class="$style.body">
      <div :class="$style.stage">
        <div ref="canvasHostRef" :class="$style.canvasHost" />

        <div v-if="!snapshot.hasModel && !loading" :class="$style.emptyOverlay">
          <div :class="$style.emptyCard">
            <div :class="$style.emptyTitle">{{ t('model3dPlugin.viewer.emptyTitle') }}</div>
            <div :class="$style.emptyDesc">{{ t('model3dPlugin.viewer.emptyDesc') }}</div>
            <button type="button" :class="$style.primaryBtn" @click="triggerFilePicker">
              {{ t('model3dPlugin.viewer.emptyAction') }}
            </button>
          </div>
        </div>

        <div v-if="loading" :class="$style.centerBadge">{{ t('model3dPlugin.viewer.parsing') }}</div>
        <div v-if="draggingOver" :class="$style.dropOverlay">{{ t('model3dPlugin.viewer.dropHint') }}</div>

        <div v-if="errorText" :class="$style.errorBanner">
          <span>{{ errorText }}</span>
          <button type="button" :class="$style.bannerClose" @click="errorText = ''">×</button>
        </div>

        <div v-if="statusText" :class="$style.statusToast">{{ statusText }}</div>

        <div v-if="snapshot.animation.names.length > 0" :class="$style.animBar">
          <button type="button" :class="$style.btn" @click="engine?.toggleAnimation()">
            {{ snapshot.animation.playing ? t('model3dPlugin.viewer.pause') : t('model3dPlugin.viewer.play') }}
          </button>
          <select
            :class="$style.animSelect"
            :value="snapshot.animation.activeIndex"
            @change="engine?.selectAnimationClip(Number(($event.target as HTMLSelectElement).value))"
          >
            <option v-for="(name, idx) in snapshot.animation.names" :key="idx" :value="idx">
              {{ name }}
            </option>
          </select>
        </div>

        <div v-if="snapshot.hasModel && statsSummary" :class="$style.statsBar">
          <span>{{ fileName }}</span>
          <span :class="$style.statsMuted">{{ statsSummary }}</span>
        </div>
      </div>

      <aside v-if="inspectorOpen && snapshot.hasModel" :class="$style.inspector">
        <div :class="$style.section">
          <div :class="$style.sectionTitle">{{ t('model3dPlugin.inspector.nodes', {count: snapshot.nodes.length}) }}</div>
          <div :class="$style.nodeList">
            <div
              v-for="node in snapshot.nodes"
              :key="node.uuid"
              :class="[$style.nodeRow, snapshot.selectedUuid === node.uuid && $style.nodeSelected]"
              :style="{paddingLeft: `${8 + Math.min(node.depth, 6) * 12}px`}"
              @click="engine?.selectObjectByUuid(node.uuid)"
            >
              <span :class="$style.nodeName" :title="node.name">{{ node.name }}</span>
              <button
                type="button"
                :class="[$style.visBtn, !node.visible && $style.visOff]"
                :title="node.visible ? t('model3dPlugin.inspector.hideNode') : t('model3dPlugin.inspector.showNode')"
                @click.stop="engine?.toggleNodeVisibility(node.uuid)"
              >
                {{ node.visible ? t('model3dPlugin.inspector.visibleShort') : t('model3dPlugin.inspector.hiddenShort') }}
              </button>
            </div>
          </div>
        </div>

        <div :class="$style.section">
          <div :class="$style.sectionTitle">{{ t('model3dPlugin.inspector.materialTitle') }}</div>
          <div v-if="snapshot.material" :class="$style.matForm">
            <div :class="$style.selectedHint">{{ snapshot.selectedName }}</div>
            <label :class="$style.field">
              <span>{{ t('model3dPlugin.inspector.color') }}</span>
              <input
                type="color"
                :value="snapshot.material.color"
                :class="$style.colorInput"
                @focus="engine?.beginMaterialEdit()"
                @input="onColorInput"
                @change="engine?.commitMaterialEdit()"
              />
            </label>
            <label v-if="snapshot.material.hasPbr" :class="$style.field">
              <span>{{ t('model3dPlugin.inspector.metalness', {value: snapshot.material.metalness.toFixed(2)}) }}</span>
              <input
                type="range"
                min="0"
                max="1"
                step="0.01"
                :value="snapshot.material.metalness"
                @pointerdown="engine?.beginMaterialEdit()"
                @input="onRangeInput('metalness', $event)"
                @change="engine?.commitMaterialEdit()"
              />
            </label>
            <label v-if="snapshot.material.hasPbr" :class="$style.field">
              <span>{{ t('model3dPlugin.inspector.roughness', {value: snapshot.material.roughness.toFixed(2)}) }}</span>
              <input
                type="range"
                min="0"
                max="1"
                step="0.01"
                :value="snapshot.material.roughness"
                @pointerdown="engine?.beginMaterialEdit()"
                @input="onRangeInput('roughness', $event)"
                @change="engine?.commitMaterialEdit()"
              />
            </label>
            <label :class="$style.field">
              <span>{{ t('model3dPlugin.inspector.opacity', {value: snapshot.material.opacity.toFixed(2)}) }}</span>
              <input
                type="range"
                min="0.05"
                max="1"
                step="0.01"
                :value="snapshot.material.opacity"
                @pointerdown="engine?.beginMaterialEdit()"
                @input="onRangeInput('opacity', $event)"
                @change="engine?.commitMaterialEdit()"
              />
            </label>
          </div>
          <div v-else :class="$style.matEmpty">{{ t('model3dPlugin.inspector.materialHint') }}</div>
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
  background: rgba(59, 130, 246, 0.16);
  border-color: rgba(59, 130, 246, 0.45);
  color: #60a5fa;
}

.light .active {
  color: #2563eb;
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
  background: rgba(255, 255, 255, 0.85);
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
  border: 1px solid rgba(59, 130, 246, 0.5);
  border-radius: 8px;
  background: rgba(59, 130, 246, 0.16);
  color: inherit;
  font-size: var(--lx-font-size-xs, 12px);
  cursor: pointer;
}

.primaryBtn:hover {
  background: rgba(59, 130, 246, 0.24);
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
  border: 1.5px dashed #3b82f6;
  border-radius: 10px;
  background: rgba(59, 130, 246, 0.12);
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

.animSelect {
  max-width: 160px;
  padding: 2px 6px;
  border: 1px solid var(--file-line, rgba(128, 128, 128, 0.25));
  border-radius: 6px;
  background: transparent;
  color: inherit;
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
  width: 230px;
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
  border-bottom: 1px solid var(--file-line, rgba(128, 128, 128, 0.16));
}

.sectionTitle {
  font-size: var(--lx-font-size-xs, 11px);
  font-weight: 600;
  color: var(--file-muted, #9ca3af);
  margin-bottom: 6px;
}

.nodeList {
  max-height: 220px;
  overflow-y: auto;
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
  cursor: pointer;
}

.nodeRow:hover {
  background: rgba(128, 128, 128, 0.12);
}

.nodeSelected {
  background: rgba(59, 130, 246, 0.18);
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

.matForm {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.selectedHint {
  font-size: var(--lx-font-size-xs, 11px);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: var(--lx-font-size-xs, 11px);
}

.colorInput {
  width: 100%;
  height: 24px;
  border: 1px solid var(--file-line, rgba(128, 128, 128, 0.25));
  border-radius: 6px;
  background: transparent;
  cursor: pointer;
}

.matEmpty {
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, #8e8e93);
  line-height: 1.5;
}
</style>
