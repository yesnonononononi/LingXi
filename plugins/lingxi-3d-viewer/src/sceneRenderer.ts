import * as THREE from 'three';
import {OrbitControls} from 'three/examples/jsm/controls/OrbitControls.js';
import {TransformControls} from 'three/examples/jsm/controls/TransformControls.js';
import {RoomEnvironment} from 'three/examples/jsm/environments/RoomEnvironment.js';

const DARK_BG = 0x16171a;
const LIGHT_BG = 0xf4f5f7;

export type FrameHandler = (deltaSeconds: number) => boolean;

/**
 * 视口渲染骨架：WebGL 上下文、相机、灯光、环境、网格、轨道与变换控件的所有者。
 *
 * <p>只负责「把场景画出来并按需调度帧」，不认模型、不认历史栈。帧循环按需启动：
 * 轨道阻尼未停或 {@link setFrameHandler} 的处理器要求续帧时才继续请求下一帧。</p>
 */
export class SceneRenderer {
  readonly renderer: THREE.WebGLRenderer;
  readonly scene: THREE.Scene;
  readonly camera: THREE.PerspectiveCamera;
  readonly orbit: OrbitControls;
  readonly transform: TransformControls;
  readonly transformHelper: THREE.Object3D;
  readonly canvas: HTMLCanvasElement;

  private readonly container: HTMLElement;
  private readonly envTexture: THREE.Texture;
  private readonly resizeObserver: ResizeObserver;
  private readonly clock = new THREE.Clock();
  private grid: THREE.GridHelper;
  private frameHandler: FrameHandler | null = null;
  private gridVisible = true;
  private isDark: boolean;
  private rafId: number | null = null;
  private disposed = false;

  constructor(container: HTMLElement, isDark: boolean) {
    this.container = container;
    this.isDark = isDark;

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
    this.canvas = this.renderer.domElement;
    this.canvas.style.display = 'block';
    this.canvas.style.width = '100%';
    this.canvas.style.height = '100%';
    container.appendChild(this.canvas);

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

    this.orbit = new OrbitControls(this.camera, this.canvas);
    this.orbit.enableDamping = true;
    this.orbit.dampingFactor = 0.08;
    this.orbit.addEventListener('change', () => this.requestRender());

    this.transform = new TransformControls(this.camera, this.canvas);
    this.transformHelper = this.transform.getHelper();
    this.scene.add(this.transformHelper);

    this.resizeObserver = new ResizeObserver(() => this.handleResize());
    this.resizeObserver.observe(container);

    this.requestRender();
  }

  /** 设置帧处理器：返回 true 表示还要继续下一帧（播放动画时用）。 */
  setFrameHandler(handler: FrameHandler | null): void {
    this.frameHandler = handler;
  }

  /** 读取并重置帧间隔，用于在开始播放动画时丢掉此前的空转时间。 */
  consumeDelta(): number {
    return this.clock.getDelta();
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

  setGridVisible(visible: boolean): void {
    this.gridVisible = visible;
    this.grid.visible = visible;
    this.requestRender();
  }

  /** 相机对准包围盒：按最长边推距离并同步近远裁剪面。 */
  fitToBox(box: THREE.Box3): void {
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

  /** 回到默认机位（没有模型时的视角）。 */
  resetCamera(): void {
    this.camera.position.set(2.8, 2.1, 3.6);
    this.orbit.target.set(0, 0, 0);
    this.orbit.update();
    this.requestRender();
  }

  requestRender(): void {
    if (this.disposed || this.rafId !== null) return;
    this.rafId = window.requestAnimationFrame(this.renderFrame);
  }

  /** 同步渲染一帧，供截图读取像素用。 */
  renderNow(): void {
    if (this.disposed) return;
    this.renderer.render(this.scene, this.camera);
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

  dispose(): void {
    if (this.disposed) return;
    this.disposed = true;
    if (this.rafId !== null) {
      window.cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
    this.resizeObserver.disconnect();
    this.transform.dispose();
    this.orbit.dispose();
    this.grid.dispose();
    this.envTexture.dispose();
    this.renderer.dispose();
    this.canvas.remove();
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

    const keepGoing = this.frameHandler?.(this.clock.getDelta()) ?? false;

    this.renderer.render(this.scene, this.camera);

    if (stillDamping || keepGoing) {
      this.requestRender();
    }
  };

  private createGrid(isDark: boolean): THREE.GridHelper {
    const major = isDark ? 0x3b404c : 0xcbd0d8;
    const minor = isDark ? 0x252830 : 0xe2e5ea;
    const helper = new THREE.GridHelper(10, 20, major, minor);
    helper.visible = this.gridVisible;
    return helper;
  }
}
