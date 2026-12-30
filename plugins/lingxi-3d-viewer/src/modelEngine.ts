import * as THREE from 'three';
import {GLTFExporter} from 'three/examples/jsm/exporters/GLTFExporter.js';
import {
  applyHistoryEntry,
  EditHistory,
  getPrimaryMaterial,
  materialEquals,
  readMaterialSnapshot,
  readMaterialState,
  snapshotTransform,
  transformEquals,
  type HistoryEntry,
  type MaterialSnapshot,
  type TransformSnapshot,
} from './editHistory';
import {computeModelStats, createModelWrapper, disposeObjectResources, loadModelFromBytes} from './modelIo';
import {t} from './i18n';
import {SceneRenderer} from './sceneRenderer';
import type {EditToolMode, EngineSnapshot, MaterialPatch, ModelStats, SceneNodeInfo} from './modelTypes';

export type {EditToolMode, EngineSnapshot, MaterialPatch} from './modelTypes';

/** 撤销栈容量：再多也没人会真的按 50 次撤销。 */
const MAX_HISTORY = 50;
/** 按下与抬起位移超过该像素数就当成拖动相机，不算点选。 */
const PICK_THRESHOLD_SQ = 16;

/**
 * 3D 模型场景引擎：把渲染（{@link SceneRenderer}）、解析（{@link loadModelFromBytes}）与历史栈
 * （{@link EditHistory}）收在一处编排，对外只暴露「加载 / 选取 / 编辑 / 导出 / 快照」这几件事。
 */
export class ModelEngine {
  private readonly core: SceneRenderer;
  private readonly onChange: (snapshot: EngineSnapshot) => void;
  private readonly history = new EditHistory(MAX_HISTORY);
  private readonly raycaster = new THREE.Raycaster();

  private modelRoot: THREE.Group | null = null;
  private selectionBox: THREE.BoxHelper | null = null;
  private selectedObject: THREE.Object3D | null = null;
  private objectMap = new Map<string, THREE.Object3D>();
  /** 场景节点表：只在载入模型时全量重建，材质与选取变化复用它。 */
  private nodes: SceneNodeInfo[] = [];
  private mixer: THREE.AnimationMixer | null = null;
  private clips: readonly THREE.AnimationClip[] = [];
  private activeAction: THREE.AnimationAction | null = null;
  private activeClipIndex = 0;
  private playing = false;

  private toolMode: EditToolMode = 'select';
  private wireframe = false;
  private showGrid = true;
  private stats: ModelStats | null = null;

  private pendingTransformBefore: {target: THREE.Object3D; snap: TransformSnapshot} | null = null;
  private pendingMaterialBefore: {target: THREE.Mesh; snap: MaterialSnapshot} | null = null;

  private pointerDownPos: {x: number; y: number} | null = null;
  /** 加载令牌：后发起的加载作废先前仍在解析中的结果，避免旧文件盖住新文件。 */
  private loadSequence = 0;
  private disposed = false;

  constructor(container: HTMLElement, isDark: boolean, onChange: (snapshot: EngineSnapshot) => void) {
    this.onChange = onChange;
    this.core = new SceneRenderer(container, isDark);
    this.core.setFrameHandler(delta => this.advanceFrame(delta));

    this.core.transform.addEventListener('change', () => {
      this.syncSelectionBox();
      this.core.requestRender();
    });
    this.core.transform.addEventListener('dragging-changed', event => {
      this.handleTransformDragging(Boolean((event as {value?: unknown}).value));
    });

    this.core.canvas.addEventListener('pointerdown', this.handlePointerDown);
    this.core.canvas.addEventListener('pointerup', this.handlePointerUp);

    this.emitSnapshot();
  }

  setTheme(isDark: boolean): void {
    this.core.setTheme(isDark);
  }

  async loadFromBytes(bytes: Uint8Array, fileName: string): Promise<void> {
    if (this.disposed) return;
    const token = ++this.loadSequence;
    const loaded = await loadModelFromBytes(bytes, fileName);

    if (this.disposed || token !== this.loadSequence) {
      disposeObjectResources(loaded.root);
      return;
    }

    this.clearModel();
    const wrapper = createModelWrapper(fileName, loaded.root);
    this.modelRoot = wrapper;
    this.core.scene.add(wrapper);
    this.rebuildIndexAndNodes();
    this.applyWireframeState();
    this.stats = computeModelStats(wrapper);
    this.setupAnimations(wrapper, loaded.animations);
    this.fitCameraToModel();
    this.emitSnapshot();
  }

  fitCameraToModel(): void {
    if (!this.modelRoot) {
      this.core.resetCamera();
      return;
    }
    const box = new THREE.Box3().setFromObject(this.modelRoot);
    if (box.isEmpty()) return;
    this.core.fitToBox(box);
  }

  setToolMode(mode: EditToolMode): void {
    this.toolMode = mode;
    if (mode === 'select') {
      this.core.transform.detach();
    } else {
      this.core.transform.setMode(mode);
      if (this.selectedObject) {
        this.core.transform.attach(this.selectedObject);
      }
    }
    this.core.requestRender();
    this.emitSnapshot();
  }

  selectObjectByUuid(uuid: string | null): void {
    const next = uuid ? (this.objectMap.get(uuid) ?? null) : null;
    this.selectedObject = next;

    if (this.selectionBox) {
      this.core.scene.remove(this.selectionBox);
      this.selectionBox.dispose();
      this.selectionBox = null;
    }

    if (next) {
      this.selectionBox = new THREE.BoxHelper(next, 0x3b82f6);
      this.core.scene.add(this.selectionBox);
      if (this.toolMode !== 'select') {
        this.core.transform.attach(next);
      } else {
        this.core.transform.detach();
      }
    } else {
      this.core.transform.detach();
    }

    this.core.requestRender();
    this.emitSnapshot();
  }

  toggleNodeVisibility(uuid: string): void {
    const obj = this.objectMap.get(uuid);
    if (!obj) return;
    obj.visible = !obj.visible;
    this.nodes = this.nodes.map(node => (node.uuid === uuid ? {...node, visible: obj.visible} : node));
    this.core.requestRender();
    this.emitSnapshot();
  }

  setWireframe(enabled: boolean): void {
    this.wireframe = enabled;
    this.applyWireframeState();
    this.core.requestRender();
    this.emitSnapshot();
  }

  setShowGrid(visible: boolean): void {
    this.showGrid = visible;
    this.core.setGridVisible(visible);
    this.emitSnapshot();
  }

  beginMaterialEdit(): void {
    const mesh = this.getSelectedMesh();
    if (!mesh) return;
    const snap = readMaterialSnapshot(mesh);
    if (!snap) return;
    this.pendingMaterialBefore = {target: mesh, snap};
  }

  previewMaterialPatch(patch: MaterialPatch): void {
    const mesh = this.getSelectedMesh();
    if (!mesh) return;
    const mat = getPrimaryMaterial(mesh);
    if (!mat) return;
    const std = mat as THREE.MeshStandardMaterial;
    if (patch.color !== undefined && std.color) {
      std.color.set(patch.color);
    }
    if (patch.metalness !== undefined && typeof std.metalness === 'number') {
      std.metalness = patch.metalness;
    }
    if (patch.roughness !== undefined && typeof std.roughness === 'number') {
      std.roughness = patch.roughness;
    }
    if (patch.opacity !== undefined) {
      mat.opacity = patch.opacity;
      mat.transparent = patch.opacity < 0.999;
      mat.needsUpdate = true;
    }
    this.core.requestRender();
    this.emitSnapshot();
  }

  commitMaterialEdit(): void {
    if (!this.pendingMaterialBefore) return;
    const {target, snap} = this.pendingMaterialBefore;
    this.pendingMaterialBefore = null;
    const after = readMaterialSnapshot(target);
    if (after && !materialEquals(snap, after)) {
      this.pushHistory({kind: 'material', target, before: snap, after});
    }
  }

  undo(): void {
    const entry = this.history.undo();
    if (!entry) return;
    this.replay(entry, 'before');
  }

  redo(): void {
    const entry = this.history.redo();
    if (!entry) return;
    this.replay(entry, 'after');
  }

  toggleAnimation(): void {
    if (!this.mixer || this.clips.length === 0) return;
    if (!this.activeAction) {
      this.activeAction = this.mixer.clipAction(this.clips[this.activeClipIndex]!);
    }
    this.playing = !this.playing;
    if (this.playing) {
      this.activeAction.paused = false;
      this.activeAction.play();
      this.core.consumeDelta();
    } else {
      this.activeAction.paused = true;
    }
    this.core.requestRender();
    this.emitSnapshot();
  }

  selectAnimationClip(index: number): void {
    if (!this.mixer || index < 0 || index >= this.clips.length) return;
    this.activeAction?.stop();
    this.activeClipIndex = index;
    this.activeAction = this.mixer.clipAction(this.clips[index]!);
    if (this.playing) {
      this.activeAction.reset().play();
      this.core.requestRender();
    }
    this.emitSnapshot();
  }

  async exportGlb(): Promise<Blob> {
    if (!this.modelRoot) {
      throw new Error(t('model3dPlugin.engine.noModelToExport'));
    }
    const exporter = new GLTFExporter();
    const result = await exporter.parseAsync(this.modelRoot, {binary: true});
    if (!(result instanceof ArrayBuffer)) {
      throw new Error(t('model3dPlugin.viewer.exportFailed'));
    }
    return new Blob([result], {type: 'model/gltf-binary'});
  }

  async capturePngBlob(): Promise<Blob> {
    const helper = this.core.transformHelper;
    const prevHelperVis = helper.visible;
    const prevBoxVis = this.selectionBox?.visible ?? false;
    helper.visible = false;
    if (this.selectionBox) this.selectionBox.visible = false;
    this.core.renderNow();
    const blob = await new Promise<Blob | null>(resolve => {
      this.core.canvas.toBlob(resolve, 'image/png');
    });
    helper.visible = prevHelperVis;
    if (this.selectionBox) this.selectionBox.visible = prevBoxVis;
    this.core.renderNow();
    if (!blob) throw new Error(t('model3dPlugin.engine.captureFailed'));
    return blob;
  }

  handleResize(): void {
    this.core.handleResize();
  }

  dispose(): void {
    if (this.disposed) return;
    this.disposed = true;
    this.core.canvas.removeEventListener('pointerdown', this.handlePointerDown);
    this.core.canvas.removeEventListener('pointerup', this.handlePointerUp);
    this.clearModel();
    this.core.dispose();
  }

  /** 帧处理器：只在播放动画时推进混合器，并要求渲染骨架续帧。 */
  private advanceFrame(delta: number): boolean {
    if (!this.playing || !this.mixer) return false;
    this.mixer.update(delta);
    this.syncSelectionBox();
    return true;
  }

  private handleTransformDragging(dragging: boolean): void {
    this.core.orbit.enabled = !dragging;
    if (dragging && this.selectedObject) {
      this.pendingTransformBefore = {target: this.selectedObject, snap: snapshotTransform(this.selectedObject)};
    } else if (!dragging && this.pendingTransformBefore) {
      const {target, snap} = this.pendingTransformBefore;
      this.pendingTransformBefore = null;
      const after = snapshotTransform(target);
      if (!transformEquals(snap, after)) {
        this.pushHistory({kind: 'transform', target, before: snap, after});
      }
    }
    this.core.requestRender();
  }

  private replay(entry: HistoryEntry, direction: 'before' | 'after'): void {
    applyHistoryEntry(entry, direction);
    if (entry.kind === 'transform') this.syncSelectionBox();
    this.core.requestRender();
    this.emitSnapshot();
  }

  private pushHistory(entry: HistoryEntry): void {
    this.history.push(entry);
    this.emitSnapshot();
  }

  private clearModel(): void {
    this.selectObjectByUuid(null);
    this.stopAnimation();
    if (this.mixer) {
      this.mixer.stopAllAction();
      this.mixer = null;
    }
    this.clips = [];
    this.activeAction = null;
    this.activeClipIndex = 0;
    this.history.clear();
    this.pendingTransformBefore = null;
    this.pendingMaterialBefore = null;
    this.objectMap.clear();
    this.nodes = [];
    if (this.modelRoot) {
      this.core.scene.remove(this.modelRoot);
      disposeObjectResources(this.modelRoot);
      this.modelRoot = null;
    }
    this.stats = null;
  }

  private stopAnimation(): void {
    this.playing = false;
    this.activeAction?.stop();
  }

  private setupAnimations(root: THREE.Object3D, clips: readonly THREE.AnimationClip[]): void {
    this.clips = clips;
    this.activeClipIndex = 0;
    this.playing = false;
    if (clips.length === 0) return;
    this.mixer = new THREE.AnimationMixer(root);
    this.activeAction = this.mixer.clipAction(clips[0]!);
  }

  private applyWireframeState(): void {
    if (!this.modelRoot) return;
    this.modelRoot.traverse(obj => {
      const mesh = obj as THREE.Mesh;
      if (!mesh.isMesh || !mesh.material) return;
      const mats = Array.isArray(mesh.material) ? mesh.material : [mesh.material];
      for (const m of mats) {
        if ('wireframe' in m) {
          (m as THREE.MeshStandardMaterial).wireframe = this.wireframe;
        }
      }
    });
  }

  private getSelectedMesh(): THREE.Mesh | null {
    if (!this.selectedObject) return null;
    const obj = this.selectedObject as THREE.Mesh;
    return obj.isMesh ? obj : null;
  }

  private syncSelectionBox(): void {
    if (this.selectionBox) {
      this.selectionBox.update();
    }
  }

  private handlePointerDown = (event: PointerEvent): void => {
    if (event.button !== 0) return;
    this.pointerDownPos = {x: event.clientX, y: event.clientY};
  };

  private handlePointerUp = (event: PointerEvent): void => {
    if (event.button !== 0 || !this.pointerDownPos) return;
    const dx = event.clientX - this.pointerDownPos.x;
    const dy = event.clientY - this.pointerDownPos.y;
    this.pointerDownPos = null;
    if (dx * dx + dy * dy > PICK_THRESHOLD_SQ || this.core.transform.dragging || !this.modelRoot) return;

    const rect = this.core.canvas.getBoundingClientRect();
    const ndc = new THREE.Vector2(
      ((event.clientX - rect.left) / rect.width) * 2 - 1,
      -((event.clientY - rect.top) / rect.height) * 2 + 1,
    );
    this.raycaster.setFromCamera(ndc, this.core.camera);
    const hits = this.raycaster.intersectObject(this.modelRoot, true);
    const visibleHit = hits.find(hit => this.isWithinVisibleChain(hit.object));
    this.selectObjectByUuid(visibleHit ? visibleHit.object.uuid : null);
  };

  /** three 的射线检测不看 `visible`，隐藏分组里的可见网格照样会被命中，这里按父链判。 */
  private isWithinVisibleChain(obj: THREE.Object3D | null): boolean {
    for (let current = obj; current; current = current.parent) {
      if (!current.visible) return false;
    }
    return true;
  }

  /** 建立 uuid → 节点索引，并同步刷新场景节点表。 */
  private rebuildIndexAndNodes(): void {
    this.objectMap.clear();
    this.nodes = [];
    if (!this.modelRoot) return;
    const list: SceneNodeInfo[] = [];
    const walk = (obj: THREE.Object3D, depth: number): void => {
      if (obj !== this.modelRoot) {
        this.objectMap.set(obj.uuid, obj);
        const isMesh = Boolean((obj as THREE.Mesh).isMesh);
        list.push({
          uuid: obj.uuid,
          name: obj.name?.trim() || `${isMesh ? 'Mesh' : 'Group'}_${list.length + 1}`,
          depth,
          visible: obj.visible,
          isMesh,
        });
      }
      for (const child of obj.children) {
        walk(child, obj === this.modelRoot ? 0 : depth + 1);
      }
    };
    walk(this.modelRoot, 0);
    this.nodes = list;
  }

  private emitSnapshot(): void {
    if (this.disposed) return;
    this.onChange({
      hasModel: this.modelRoot !== null,
      stats: this.stats,
      nodes: this.nodes,
      selectedUuid: this.selectedObject?.uuid ?? null,
      selectedName: this.selectedObject?.name?.trim() || (this.selectedObject ? t('model3dPlugin.engine.selectedNode') : ''),
      material: readMaterialState(this.getSelectedMesh()),
      toolMode: this.toolMode,
      wireframe: this.wireframe,
      showGrid: this.showGrid,
      canUndo: this.history.canUndo,
      canRedo: this.history.canRedo,
      animation: {
        names: this.clips.map((c, idx) => c.name || t('model3dPlugin.engine.animationFallback', {index: idx + 1})),
        activeIndex: this.activeClipIndex,
        playing: this.playing,
      },
    });
  }
}
