import * as THREE from 'three';
import {OrbitControls} from 'three/examples/jsm/controls/OrbitControls.js';
import {RoomEnvironment} from 'three/examples/jsm/environments/RoomEnvironment.js';
import {FBXLoader} from 'three/examples/jsm/loaders/FBXLoader.js';
import {GLTFLoader} from 'three/examples/jsm/loaders/GLTFLoader.js';
import {OBJLoader} from 'three/examples/jsm/loaders/OBJLoader.js';
import {STLLoader} from 'three/examples/jsm/loaders/STLLoader.js';
import {getFileExtension} from './host';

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

export interface AnimationInfo {
  readonly names: readonly string[];
  readonly activeIndex: number;
  readonly playing: boolean;
}

export interface EngineSnapshot {
  readonly hasModel: boolean;
  readonly stats: ModelStats | null;
  readonly nodes: readonly SceneNodeInfo[];
  readonly wireframe: boolean;
  readonly showGrid: boolean;
  readonly animation: AnimationInfo;
}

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

/**
 * 3D 模型场景引擎：负责 WebGL 按需渲染、模型解析、视角控制、节点显隐与动画播放。
 */
export class ModelEngine {
  private readonly container: HTMLElement;
  private readonly onChange: (snapshot: EngineSnapshot) => void;
  private readonly renderer: THREE.WebGLRenderer;
  private readonly scene: THREE.Scene;
  private readonly camera: THREE.PerspectiveCamera;
  private readonly orbit: OrbitControls;
  private readonly envTexture: THREE.Texture;
  private readonly clock = new THREE.Clock();
  private readonly resizeObserver: ResizeObserver;

  private grid: THREE.GridHelper;
  private modelRoot: THREE.Group | null = null;
  private objectMap = new Map<string, THREE.Object3D>();
  private mixer: THREE.AnimationMixer | null = null;
  private clips: THREE.AnimationClip[] = [];
  private activeAction: THREE.AnimationAction | null = null;
  private activeClipIndex = 0;
  private playing = false;

  private wireframe = false;
  private showGrid = true;
  private isDark = true;
  private stats: ModelStats | null = null;

  private rafId: number | null = null;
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
    this.stopAnimation();
    if (this.mixer) {
      this.mixer.stopAllAction();
      this.mixer = null;
    }
    this.clips = [];
    this.activeAction = null;
    this.activeClipIndex = 0;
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

  async capturePngBlob(): Promise<Blob> {
    this.renderer.render(this.scene, this.camera);
    const blob = await new Promise<Blob | null>(resolve => {
      this.renderer.domElement.toBlob(resolve, 'image/png');
    });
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

  private emitSnapshot(): void {
    if (this.disposed) return;
    this.onChange({
      hasModel: this.modelRoot !== null,
      stats: this.stats,
      nodes: this.buildNodeList(),
      wireframe: this.wireframe,
      showGrid: this.showGrid,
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
    this.clearModel();
    this.orbit.dispose();
    this.grid.dispose();
    this.envTexture.dispose();
    this.renderer.dispose();
    this.renderer.domElement.remove();
  }
}
