// 只需类型：真正的几何对象由调用方传进来，这里不构造任何 three 实例
import type * as THREE from 'three';
import type {MaterialState} from './modelTypes';

/** 变换快照：撤销栈存的是前后两份，不回读场景。 */
export interface TransformSnapshot {
  readonly position: THREE.Vector3;
  readonly quaternion: THREE.Quaternion;
  readonly scale: THREE.Vector3;
}

/** 材质快照：只覆盖插件能改的四个观感字段。 */
export interface MaterialSnapshot {
  readonly color: number;
  readonly metalness: number;
  readonly roughness: number;
  readonly opacity: number;
  readonly transparent: boolean;
}

export type HistoryEntry =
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

export function getPrimaryMaterial(mesh: THREE.Mesh): THREE.Material | null {
  if (!mesh.material) return null;
  return Array.isArray(mesh.material) ? (mesh.material[0] ?? null) : mesh.material;
}

export function snapshotTransform(obj: THREE.Object3D): TransformSnapshot {
  return {
    position: obj.position.clone(),
    quaternion: obj.quaternion.clone(),
    scale: obj.scale.clone(),
  };
}

export function applyTransform(obj: THREE.Object3D, snap: TransformSnapshot): void {
  obj.position.copy(snap.position);
  obj.quaternion.copy(snap.quaternion);
  obj.scale.copy(snap.scale);
  obj.updateMatrixWorld(true);
}

export function transformEquals(a: TransformSnapshot, b: TransformSnapshot): boolean {
  return (
    a.position.distanceToSquared(b.position) < 1e-10 &&
    a.quaternion.angleTo(b.quaternion) < 1e-5 &&
    a.scale.distanceToSquared(b.scale) < 1e-10
  );
}

export function materialEquals(a: MaterialSnapshot, b: MaterialSnapshot): boolean {
  return (
    a.color === b.color &&
    Math.abs(a.metalness - b.metalness) < 1e-4 &&
    Math.abs(a.roughness - b.roughness) < 1e-4 &&
    Math.abs(a.opacity - b.opacity) < 1e-4 &&
    a.transparent === b.transparent
  );
}

export function readMaterialSnapshot(mesh: THREE.Mesh): MaterialSnapshot | null {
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

export function applyMaterialSnapshot(mesh: THREE.Mesh, snap: MaterialSnapshot): void {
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

/** 读当前选中网格的材质状态（供检查器表单回填）。 */
export function readMaterialState(mesh: THREE.Mesh | null): MaterialState | null {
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

/** 把一条历史记录回放到 `before`（撤销）或 `after`（重做）。 */
export function applyHistoryEntry(entry: HistoryEntry, direction: 'before' | 'after'): void {
  const snap = entry[direction];
  if (entry.kind === 'transform') {
    applyTransform(entry.target, snap as TransformSnapshot);
  } else {
    applyMaterialSnapshot(entry.target, snap as MaterialSnapshot);
  }
}

/** 变换 / 材质的撤销重做栈：只管存取与容量，回放交给 {@link applyHistoryEntry}。 */
export class EditHistory {
  private undoStack: HistoryEntry[] = [];
  private redoStack: HistoryEntry[] = [];

  constructor(private readonly limit: number) {}

  get canUndo(): boolean {
    return this.undoStack.length > 0;
  }

  get canRedo(): boolean {
    return this.redoStack.length > 0;
  }

  /** 记一笔新操作：超过容量丢最旧的一条，并清空重做栈。 */
  push(entry: HistoryEntry): void {
    this.undoStack.push(entry);
    if (this.undoStack.length > this.limit) this.undoStack.shift();
    this.redoStack = [];
  }

  undo(): HistoryEntry | null {
    const entry = this.undoStack.pop();
    if (!entry) return null;
    this.redoStack.push(entry);
    return entry;
  }

  redo(): HistoryEntry | null {
    const entry = this.redoStack.pop();
    if (!entry) return null;
    this.undoStack.push(entry);
    return entry;
  }

  clear(): void {
    this.undoStack = [];
    this.redoStack = [];
  }
}
