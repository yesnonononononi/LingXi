import * as THREE from 'three';
import {OrbitControls} from 'three/examples/jsm/controls/OrbitControls.js';
import {TransformControls} from 'three/examples/jsm/controls/TransformControls.js';
import {RoomEnvironment} from 'three/examples/jsm/environments/RoomEnvironment.js';
import {GLTFExporter} from 'three/examples/jsm/exporters/GLTFExporter.js';
import {FBXLoader} from 'three/examples/jsm/loaders/FBXLoader.js';
import {GLTFLoader} from 'three/examples/jsm/loaders/GLTFLoader.js';
import {OBJLoader} from 'three/examples/jsm/loaders/OBJLoader.js';
import {STLLoader} from 'three/examples/jsm/loaders/STLLoader.js';
import {getFileExtension} from './host';

export type EditToolMode = 'select' | 'translate' | 'rotate' | 'scale';

export interface ModelStats {
  readonly meshCount: number;
  readonly vertices: number;
  readonly triangles: number;
  readonly sizeX: number;
  readonly sizeY: number;
  readonly sizeZ: number;
}

export interface SceneNodeInfo {
  readonly uuid: string;
  readonly name: string;
  readonly depth: number;
  readonly visible: boolean;
  readonly isMesh: boolean;
}

export interface MaterialState {
  readonly color: string;
  readonly metalness: number;
  readonly roughness: number;
  readonly opacity: number;
  readonly hasPbr: boolean;
}

export interface MaterialPatch {
  readonly color?: string;
  readonly metalness?: number;
  readonly roughness?: number;
  readonly opacity?: number;
}

export interface AnimationInfo {
  readonly names: readonly string[];
  readonly activeIndex: number;
  readonly playing: boolean;
}

export interface EngineSnapshot {
  readonly hasModel: boolean;
  readonly stats: ModelStats | null;
  readonly nodes: readonly SceneNodeInfo[];
  readonly selectedUuid: string | null;
  readonly selectedName: string;
  readonly material: MaterialState | null;
  readonly toolMode: EditToolMode;
  readonly wireframe: boolean;
  readonly showGrid: boolean;
  readonly canUndo: boolean;
  readonly canRedo: boolean;
  readonly animation: AnimationInfo;
}

interface TransformSnapshot {
  readonly position: THREE.Vector3;
  readonly quaternion: THREE.Quaternion;
  readonly scale: THREE.Vector3;
}

interface MaterialSnapshot {
  readonly color: number;
  readonly metalness: number;
  readonly roughness: number;
  readonly opacity: number;
  readonly transparent: boolean;
}

type HistoryEntry =
  | {
      readonly kind: 'transform';
      readonly target: THREE.Object3D;
      readonly before: TransformSnapshot;
      readonly after: TransformSnapshot;
    }
  | {
      readonly kind: 'material';
      readonly target: THREE.Mesh;
      readonly before: MaterialSnapshot;
      readonly after: MaterialSnapshot;
    };

const MAX_HISTORY = 50;
const DARK_BG = 0x16171a;
const LIGHT_BG = 0xf4f5f7;

function disposeObjectResources(root: THREE.Object3D): void {
  root.traverse(obj => {
    const mesh = obj as THREE.Mesh;
    if (mesh.geometry) {
      mesh.geometry.dispose();
    }
    const mat = mesh.material;
    if (!mat) return;
    const list = Array.isArray(mat) ? mat : [mat];
    for (const item of list) {
      for (const value of Object.values(item)) {
        if (value && typeof value === 'object' && 'isTexture' in value && value.isTexture) {
          (value as THREE.Texture).dispose();
        }
      }
      item.dispose();
    }
  });
}

function getPrimaryMaterial(mesh: THREE.Mesh): THREE.Material | null {
  if (!mesh.material) return null;
  return Array.isArray(mesh.material) ? (mesh.material[0] ?? null) : mesh.material;
}

function readMaterialSnapshot(mesh: THREE.Mesh): MaterialSnapshot | null {
  const mat = getPrimaryMaterial(mesh);
  if (!mat) return null;
  const std = mat as THREE.MeshStandardMaterial;
  const color = std.color ? std.color.getHex() : 0xcccccc;
  return {
    color,
    metalness: typeof std.metalness === 'number' ? std.metalness : 0,
    roughness: typeof std.roughness === 'number' ? std.roughness : 0.5,
    opacity: typeof mat.opacity === 'number' ? mat.opacity : 1,
    transparent: Boolean(mat.transparent),
  };
}

function applyMaterialSnapshot(mesh: THREE.Mesh, snap: MaterialSnapshot): void {
  const mat = getPrimaryMaterial(mesh);
  if (!mat) return;
  const std = mat as THREE.MeshStandardMaterial;
  if (std.color) std.color.setHex(snap.color);
  if (typeof std.metalness === 'number') std.metalness = snap.metalness;
  if (typeof std.roughness === 'number') std.roughness = snap.roughness;
  mat.opacity = snap.opacity;
  mat.transparent = snap.transparent;
  mat.needsUpdate = true;
}

function snapshotTransform(obj: THREE.Object3D): TransformSnapshot {
  return {
    position: obj.position.clone(),
    quaternion: obj.quaternion.clone(),
    scale: obj.scale.clone(),
  };
}

function applyTransform(obj: THREE.Object3D, snap: TransformSnapshot): void {
  obj.position.copy(snap.position);
  obj.quaternion.copy(snap.quaternion);
  obj.scale.copy(snap.scale);
  obj.updateMatrixWorld(true);
}

function transformEquals(a: TransformSnapshot, b: TransformSnapshot): boolean {
  return (
    a.position.distanceToSquared(b.position) < 1e-10 &&
    a.quaternion.angleTo(b.quaternion) < 1e-5 &&
    a.scale.distanceToSquared(b.scale) < 1e-10
  );
}

function materialEquals(a: MaterialSnapshot, b: MaterialSnapshot): boolean {
  return (
    a.color === b.color &&
    Math.abs(a.metalness - b.metalness) < 1e-4 &&
    Math.abs(a.roughness - b.roughness) < 1e-4 &&
    Math.abs(a.opacity - b.opacity) < 1e-4 &&
    a.transparent === b.transparent
  );
}

/**
 * 3D 模型场景引擎：负责 WebGL 渲染、按需帧调度、模型解析、射线拾取、变换编辑与撤销栈。
 */
export class ModelEngine {
  private readonly container: HTMLElement;
  private readonly onChange: (snapshot: EngineSnapshot) => void;
  private readonly renderer: THREE.WebGLRenderer;
  private readonly scene: THREE.Scene;
  private readonly camera: THREE.PerspectiveCamera;
  private readonly orbit: OrbitControls;
  private readonly transform: TransformControls;
  private readonly transformHelper: THREE.Object3D;
  private readonly envTexture: THREE.Texture;
  private readonly raycaster = new THREE.Raycaster();
  private readonly clock = new THREE.Clock();
  private readonly resizeObserver: ResizeObserver;

  private grid: THREE.GridHelper;
  private modelRoot: THREE.Group | null = null;
  private selectionBox: THREE.BoxHelper | null = null;
  private selectedObject: THREE.Object3D | null = null;
  private objectMap = new Map<string, THREE.Object3D>();
  private mixer: THREE.AnimationMixer | null = null;
  private clips: THREE.AnimationClip[] = [];
  private activeAction: THREE.AnimationAction | null = null;
  private activeClipIndex = 0;
  private playing = false;

  private toolMode: EditToolMode = 'select';
  private wireframe = false;
  private showGrid = true;
  private isDark = true;
  private stats: ModelStats | null = null;

  private undoStack: HistoryEntry[] = [];
  private redoStack: HistoryEntry[] = [];
  private pendingTransformBefore: {target: THREE.Object3D; snap: TransformSnapshot} | null = null;
  private pendingMaterialBefore: {target: THREE.Mesh; snap: MaterialSnapshot} | null = null;

  private rafId: number | null = null;
  private pointerDownPos: {x: number; y: number} | null = null;
  private disposed = false;

  constructor(container: HTMLElement, isDark: boolean, onChange: (snapshot: EngineSnapshot) => void) {
    this.container = container;
    this.isDark = isDark;
    this.onChange = onChange;

    this.scene = new THREE.Scene();
    this.scene.background = new THREE.Color(isDark ? DARK_BG : LIGHT_BG);

    const width = Math.max(container.clientWidth, 1);
    const height = Math.max(container.clientHeight, 1);
    this.camera = new THREE.PerspectiveCamera(45, width / height, 0.01, 2000);
    this.camera.position.set(2.8, 2.1, 3.6);

    this.renderer = new THREE.WebGLRenderer({
      antialias: true,
      alpha: false,
      preserveDrawingBuffer: true,
      powerPreference: 'high-performance',
    });
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    this.renderer.setSize(width, height);
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = 1.0;
    this.renderer.outputColorSpace = THREE.SRGBColorSpace;
    this.renderer.domElement.style.display = 'block';
    this.renderer.domElement.style.width = '100%';
    this.renderer.domElement.style.height = '100%';
    container.appendChild(this.renderer.domElement);

    const pmrem = new THREE.PMREMGenerator(this.renderer);
    const env = new RoomEnvironment();
    this.envTexture = pmrem.fromScene(env, 0.04).texture;
    this.scene.environment = this.envTexture;
    env.dispose();
    pmrem.dispose();

    const ambient = new THREE.AmbientLight(0xffffff, 0.45);
    const keyLight = new THREE.DirectionalLight(0xffffff, 1.15);
    keyLight.position.set(5, 8, 6);
    this.scene.add(ambient, keyLight);

    this.grid = this.createGrid(isDark);
    this.scene.add(this.grid);

    this.orbit = new OrbitControls(this.camera, this.renderer.domElement);
    this.orbit.enableDamping = true;
    this.orbit.dampingFactor = 0.08;
    this.orbit.addEventListener('change', () => this.requestRender());

    this.transform = new TransformControls(this.camera, this.renderer.domElement);
    this.transformHelper = this.transform.getHelper();
    this.scene.add(this.transformHelper);
    this.transform.addEventListener('change', () => {
      this.syncSelectionBox();
      this.requestRender();
    });
    this.transform.addEventListener('dragging-changed', event => {
      const dragging = Boolean(event.value);
      this.orbit.enabled = !dragging;
      if (dragging && this.selectedObject) {
        this.pendingTransformBefore = {
          target: this.selectedObject,
          snap: snapshotTransform(this.selectedObject),
        };
      } else if (!dragging && this.pendingTransformBefore) {
        const {target, snap} = this.pendingTransformBefore;
        this.pendingTransformBefore = null;
        const after = snapshotTransform(target);
        if (!transformEquals(snap, after)) {
          this.pushHistory({kind: 'transform', target, before: snap, after});
        }
      }
      this.requestRender();
    });

    this.renderer.domElement.addEventListener('pointerdown', this.handlePointerDown);
    this.renderer.domElement.addEventListener('pointerup', this.handlePointerUp);

    this.resizeObserver = new ResizeObserver(() => this.handleResize());
    this.resizeObserver.observe(container);

    this.requestRender();
    this.emitSnapshot();
  }

  private createGrid(isDark: boolean): THREE.GridHelper {
    const major = isDark ? 0x3b404c : 0xcbd0d8;
    const minor = isDark ? 0x252830 : 0xe2e5ea;
    const helper = new THREE.GridHelper(10, 20, major, minor);
    helper.visible = this.showGrid;
    return helper;
  }

  setTheme(isDark: boolean): void {
    if (this.isDark === isDark || this.disposed) return;
    this.isDark = isDark;
    this.scene.background = new THREE.Color(isDark ? DARK_BG : LIGHT_BG);
    this.scene.remove(this.grid);
    this.grid.dispose();
    this.grid = this.createGrid(isDark);
    this.scene.add(this.grid);
    this.requestRender();
  }

  async loadFromBytes(bytes: Uint8Array, fileName: string): Promise<void> {
    if (this.disposed) return;
    const ext = getFileExtension(fileName);
    const buffer = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer;

    let loadedRoot: THREE.Object3D;
    let animations: THREE.AnimationClip[] = [];

    if (ext === '.glb' || ext === '.gltf') {
      const loader = new GLTFLoader();
      const gltf = await new Promise<{scene: THREE.Group; animations: THREE.AnimationClip[]}>((resolve, reject) => {
        loader.parse(buffer, '', resolve, reject);
      });
      loadedRoot = gltf.scene;
      animations = gltf.animations ?? [];
    } else if (ext === '.fbx') {
      const loader = new FBXLoader();
      const group = loader.parse(buffer, '');
      loadedRoot = group;
      animations = group.animations ?? [];
    } else if (ext === '.obj') {
      const loader = new OBJLoader();
      const text = new TextDecoder().decode(bytes);
      loadedRoot = loader.parse(text);
    } else if (ext === '.stl') {
      const loader = new STLLoader();
      const geometry = loader.parse(buffer);
      geometry.computeVertexNormals();
      const material = new THREE.MeshStandardMaterial({
        color: 0xb4bcc8,
        metalness: 0.15,
        roughness: 0.55,
      });
      const mesh = new THREE.Mesh(geometry, material);
      mesh.name = fileName.replace(/\.[^.]+$/, '') || 'STL Mesh';
      loadedRoot = mesh;
    } else {
      throw new Error(`暂不支持的模型格式：${ext || fileName}`);
    }

    if (this.disposed) {
      disposeObjectResources(loadedRoot);
      return;
    }

    this.clearModel();

    const wrapper = new THREE.Group();
    wrapper.name = fileName;
    wrapper.add(loadedRoot);

    // 将模型底面对齐到 Y=0 且水平居中，不改动原始缩放比例以便导出保持原尺寸
    wrapper.updateMatrixWorld(true);
    const box = new THREE.Box3().setFromObject(wrapper);
    if (!box.isEmpty()) {
      const center = box.getCenter(new THREE.Vector3());
      loadedRoot.position.x -= center.x;
      loadedRoot.position.z -= center.z;
      loadedRoot.position.y -= box.min.y;
    }

    this.modelRoot = wrapper;
    this.scene.add(wrapper);
    this.rebuildObjectIndex();
    this.applyWireframeState();
    this.stats = this.computeStats(wrapper);
    this.setupAnimations(wrapper, animations);
    this.fitCameraToModel();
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
    this.undoStack = [];
    this.redoStack = [];
    this.pendingTransformBefore = null;
    this.pendingMaterialBefore = null;
    this.objectMap.clear();
    if (this.modelRoot) {
      this.scene.remove(this.modelRoot);
      disposeObjectResources(this.modelRoot);
      this.modelRoot = null;
    }
    this.stats = null;
  }

  private rebuildObjectIndex(): void {
    this.objectMap.clear();
    if (!this.modelRoot) return;
    this.modelRoot.traverse(obj => {
      if (obj !== this.modelRoot) {
        this.objectMap.set(obj.uuid, obj);
      }
    });
  }

  private computeStats(root: THREE.Object3D): ModelStats {
    let meshCount = 0;
    let vertices = 0;
    let triangles = 0;
    root.traverse(obj => {
      const mesh = obj as THREE.Mesh;
      if (!mesh.isMesh || !mesh.geometry) return;
      meshCount += 1;
      const pos = mesh.geometry.getAttribute('position');
      if (pos) vertices += pos.count;
      const idx = mesh.geometry.getIndex();
      if (idx) {
        triangles += Math.floor(idx.count / 3);
      } else if (pos) {
        triangles += Math.floor(pos.count / 3);
      }
    });
    const box = new THREE.Box3().setFromObject(root);
    const size = box.isEmpty() ? new THREE.Vector3() : box.getSize(new THREE.Vector3());
    return {
      meshCount,
      vertices,
      triangles,
      sizeX: Number(size.x.toFixed(2)),
      sizeY: Number(size.y.toFixed(2)),
      sizeZ: Number(size.z.toFixed(2)),
    };
  }

  private setupAnimations(root: THREE.Object3D, clips: THREE.AnimationClip[]): void {
    this.clips = clips;
    this.activeClipIndex = 0;
    this.playing = false;
    if (clips.length === 0) return;
    this.mixer = new THREE.AnimationMixer(root);
    this.activeAction = this.mixer.clipAction(clips[0]!);
  }

  fitCameraToModel(): void {
    if (!this.modelRoot) {
      this.camera.position.set(2.8, 2.1, 3.6);
      this.orbit.target.set(0, 0, 0);
      this.orbit.update();
      this.requestRender();
      return;
    }
    const box = new THREE.Box3().setFromObject(this.modelRoot);
    if (box.isEmpty()) return;
    const size = box.getSize(new THREE.Vector3());
    const center = box.getCenter(new THREE.Vector3());
    const maxDim = Math.max(size.x, size.y, size.z, 0.1);
    const fov = THREE.MathUtils.degToRad(this.camera.fov);
    const dist = (maxDim / (2 * Math.tan(fov / 2))) * 1.55;

    this.camera.near = Math.max(maxDim / 1000, 0.005);
    this.camera.far = Math.max(maxDim * 120, 500);
    this.camera.updateProjectionMatrix();

    this.orbit.target.copy(center);
    this.camera.position.set(center.x + dist * 0.72, center.y + dist * 0.52, center.z + dist * 0.85);
    this.orbit.update();
    this.requestRender();
  }

  setToolMode(mode: EditToolMode): void {
    this.toolMode = mode;
    if (mode === 'select') {
      this.transform.detach();
    } else {
      this.transform.setMode(mode);
      if (this.selectedObject) {
        this.transform.attach(this.selectedObject);
      }
    }
    this.requestRender();
    this.emitSnapshot();
  }

  selectObjectByUuid(uuid: string | null): void {
    const next = uuid ? (this.objectMap.get(uuid) ?? null) : null;
    this.selectedObject = next;

    if (this.selectionBox) {
      this.scene.remove(this.selectionBox);
      this.selectionBox.dispose();
      this.selectionBox = null;
    }

    if (next) {
      this.selectionBox = new THREE.BoxHelper(next, 0x3b82f6);
      this.scene.add(this.selectionBox);
      if (this.toolMode !== 'select') {
        this.transform.attach(next);
      } else {
        this.transform.detach();
      }
    } else {
      this.transform.detach();
    }

    this.requestRender();
    this.emitSnapshot();
  }

  toggleNodeVisibility(uuid: string): void {
    const obj = this.objectMap.get(uuid);
    if (!obj) return;
    obj.visible = !obj.visible;
    this.requestRender();
    this.emitSnapshot();
  }

  setWireframe(enabled: boolean): void {
    this.wireframe = enabled;
    this.applyWireframeState();
    this.requestRender();
    this.emitSnapshot();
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

  setShowGrid(visible: boolean): void {
    this.showGrid = visible;
    this.grid.visible = visible;
    this.requestRender();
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
    this.requestRender();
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
    const entry = this.undoStack.pop();
    if (!entry) return;
    if (entry.kind === 'transform') {
      applyTransform(entry.target, entry.before);
      this.syncSelectionBox();
    } else {
      applyMaterialSnapshot(entry.target, entry.before);
    }
    this.redoStack.push(entry);
    this.requestRender();
    this.emitSnapshot();
  }

  redo(): void {
    const entry = this.redoStack.pop();
    if (!entry) return;
    if (entry.kind === 'transform') {
      applyTransform(entry.target, entry.after);
      this.syncSelectionBox();
    } else {
      applyMaterialSnapshot(entry.target, entry.after);
    }
    this.undoStack.push(entry);
    this.requestRender();
    this.emitSnapshot();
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
      this.clock.getDelta();
      this.requestRender();
    } else {
      this.activeAction.paused = true;
    }
    this.emitSnapshot();
  }

  selectAnimationClip(index: number): void {
    if (!this.mixer || index < 0 || index >= this.clips.length) return;
    this.activeAction?.stop();
    this.activeClipIndex = index;
    this.activeAction = this.mixer.clipAction(this.clips[index]!);
    if (this.playing) {
      this.activeAction.reset().play();
      this.requestRender();
    }
    this.emitSnapshot();
  }

  private stopAnimation(): void {
    this.playing = false;
    this.activeAction?.stop();
  }

  async exportGlb(): Promise<Blob> {
    if (!this.modelRoot) {
      throw new Error('当前没有可导出的 3D 模型');
    }
    const exporter = new GLTFExporter();
    const result = await exporter.parseAsync(this.modelRoot, {binary: true});
    if (!(result instanceof ArrayBuffer)) {
      throw new Error('导出 GLB 失败');
    }
    return new Blob([result], {type: 'model/gltf-binary'});
  }

  async capturePngBlob(): Promise<Blob> {
    const prevHelperVis = this.transformHelper.visible;
    const prevBoxVis = this.selectionBox?.visible ?? false;
    this.transformHelper.visible = false;
    if (this.selectionBox) this.selectionBox.visible = false;
    this.renderer.render(this.scene, this.camera);
    const blob = await new Promise<Blob | null>(resolve => {
      this.renderer.domElement.toBlob(resolve, 'image/png');
    });
    this.transformHelper.visible = prevHelperVis;
    if (this.selectionBox) this.selectionBox.visible = prevBoxVis;
    this.renderer.render(this.scene, this.camera);
    if (!blob) throw new Error('视口截图生成失败');
    return blob;
  }

  handleResize(): void {
    if (this.disposed) return;
    const width = this.container.clientWidth;
    const height = this.container.clientHeight;
    if (width <= 0 || height <= 0) return;
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    this.renderer.setSize(width, height);
    this.requestRender();
  }

  private pushHistory(entry: HistoryEntry): void {
    this.undoStack.push(entry);
    if (this.undoStack.length > MAX_HISTORY) {
      this.undoStack.shift();
    }
    this.redoStack = [];
    this.emitSnapshot();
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
    if (dx * dx + dy * dy > 16 || this.transform.dragging || !this.modelRoot) return;

    const rect = this.renderer.domElement.getBoundingClientRect();
    const ndc = new THREE.Vector2(
      ((event.clientX - rect.left) / rect.width) * 2 - 1,
      -((event.clientY - rect.top) / rect.height) * 2 + 1,
    );
    this.raycaster.setFromCamera(ndc, this.camera);
    const hits = this.raycaster.intersectObject(this.modelRoot, true);
    const visibleHit = hits.find(hit => hit.object.visible);
    this.selectObjectByUuid(visibleHit ? visibleHit.object.uuid : null);
  };

  requestRender(): void {
    if (this.disposed || this.rafId !== null) return;
    this.rafId = window.requestAnimationFrame(this.renderFrame);
  }

  private renderFrame = (): void => {
    this.rafId = null;
    if (this.disposed) return;

    const prevPos = this.camera.position.clone();
    const prevTarget = this.orbit.target.clone();
    this.orbit.update();
    const stillDamping =
      prevPos.distanceToSquared(this.camera.position) > 1e-10 ||
      prevTarget.distanceToSquared(this.orbit.target) > 1e-10;

    if (this.playing && this.mixer) {
      this.mixer.update(this.clock.getDelta());
      this.syncSelectionBox();
    }

    this.renderer.render(this.scene, this.camera);

    if (stillDamping || (this.playing && this.mixer)) {
      this.requestRender();
    }
  };

  private buildNodeList(): SceneNodeInfo[] {
    if (!this.modelRoot) return [];
    const list: SceneNodeInfo[] = [];
    const walk = (obj: THREE.Object3D, depth: number): void => {
      if (obj !== this.modelRoot) {
        const isMesh = Boolean((obj as THREE.Mesh).isMesh);
        const fallback = isMesh ? 'Mesh' : 'Group';
        list.push({
          uuid: obj.uuid,
          name: obj.name?.trim() || `${fallback}_${list.length + 1}`,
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
    return list;
  }

  private readSelectedMaterialState(): MaterialState | null {
    const mesh = this.getSelectedMesh();
    if (!mesh) return null;
    const mat = getPrimaryMaterial(mesh);
    if (!mat) return null;
    const std = mat as THREE.MeshStandardMaterial;
    const hasPbr = typeof std.metalness === 'number' && typeof std.roughness === 'number';
    return {
      color: std.color ? `#${std.color.getHexString()}` : '#cccccc',
      metalness: hasPbr ? Number(std.metalness.toFixed(2)) : 0,
      roughness: hasPbr ? Number(std.roughness.toFixed(2)) : 0.5,
      opacity: Number((mat.opacity ?? 1).toFixed(2)),
      hasPbr,
    };
  }

  private emitSnapshot(): void {
    if (this.disposed) return;
    this.onChange({
      hasModel: this.modelRoot !== null,
      stats: this.stats,
      nodes: this.buildNodeList(),
      selectedUuid: this.selectedObject?.uuid ?? null,
      selectedName: this.selectedObject?.name?.trim() || (this.selectedObject ? '已选节点' : ''),
      material: this.readSelectedMaterialState(),
      toolMode: this.toolMode,
      wireframe: this.wireframe,
      showGrid: this.showGrid,
      canUndo: this.undoStack.length > 0,
      canRedo: this.redoStack.length > 0,
      animation: {
        names: this.clips.map((c, idx) => c.name || `动画 ${idx + 1}`),
        activeIndex: this.activeClipIndex,
        playing: this.playing,
      },
    });
  }

  dispose(): void {
    if (this.disposed) return;
    this.disposed = true;
    if (this.rafId !== null) {
      window.cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
    this.resizeObserver.disconnect();
    this.renderer.domElement.removeEventListener('pointerdown', this.handlePointerDown);
    this.renderer.domElement.removeEventListener('pointerup', this.handlePointerUp);
    this.clearModel();
    this.transform.dispose();
    this.orbit.dispose();
    this.grid.dispose();
    this.envTexture.dispose();
    this.renderer.dispose();
    this.renderer.domElement.remove();
  }
}
