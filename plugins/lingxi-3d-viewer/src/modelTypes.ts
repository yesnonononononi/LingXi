/** 编辑工具模式：选择 / 移动 / 旋转 / 缩放。 */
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

/** 引擎向视图层推送的只读快照。 */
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
