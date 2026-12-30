import * as THREE from 'three';
import {FBXLoader} from 'three/examples/jsm/loaders/FBXLoader.js';
import {GLTFLoader} from 'three/examples/jsm/loaders/GLTFLoader.js';
import {OBJLoader} from 'three/examples/jsm/loaders/OBJLoader.js';
import {STLLoader} from 'three/examples/jsm/loaders/STLLoader.js';
import {getFileExtension} from './host';
import {t} from './i18n';
import type {ModelStats} from './modelTypes';

/** 解析产物：场景根节点与该文件自带的动画片段。 */
export interface LoadedModel {
  readonly root: THREE.Object3D;
  readonly animations: readonly THREE.AnimationClip[];
}

/** 按后缀选择解析器。GLB / GLTF / FBX / OBJ / STL 之外的格式明确报错，不静默返回空场景。 */
export async function loadModelFromBytes(bytes: Uint8Array, fileName: string): Promise<LoadedModel> {
  const ext = getFileExtension(fileName);
  const buffer = bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer;

  if (ext === '.glb' || ext === '.gltf') {
    const loader = new GLTFLoader();
    const gltf = await new Promise<{scene: THREE.Group; animations: THREE.AnimationClip[]}>((resolve, reject) => {
      loader.parse(buffer, '', resolve, reject);
    });
    return {root: gltf.scene, animations: gltf.animations ?? []};
  }
  if (ext === '.fbx') {
    const group = new FBXLoader().parse(buffer, '');
    return {root: group, animations: group.animations ?? []};
  }
  if (ext === '.obj') {
    return {root: new OBJLoader().parse(new TextDecoder().decode(bytes)), animations: []};
  }
  if (ext === '.stl') {
    const geometry = new STLLoader().parse(buffer);
    geometry.computeVertexNormals();
    const material = new THREE.MeshStandardMaterial({color: 0xb4bcc8, metalness: 0.15, roughness: 0.55});
    const mesh = new THREE.Mesh(geometry, material);
    mesh.name = fileName.replace(/\.[^.]+$/, '') || 'STL Mesh';
    return {root: mesh, animations: []};
  }
  throw new Error(t('model3dPlugin.engine.unsupportedFormat', {ext: ext || fileName}));
}

/**
 * 把解析结果套进一个以文件名为名的容器，并将模型底面对齐到 Y=0、水平居中。
 *
 * <p>只平移容器内的加载结果，不动原始缩放比例，导出时尺寸仍与源文件一致。</p>
 */
export function createModelWrapper(fileName: string, loadedRoot: THREE.Object3D): THREE.Group {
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
  return wrapper;
}

/** 释放一棵子树里的几何体、材质与材质上挂的贴图。 */
export function disposeObjectResources(root: THREE.Object3D): void {
  root.traverse(obj => {
    const mesh = obj as THREE.Mesh;
    mesh.geometry?.dispose();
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

/** 统计网格数、顶点数、三角面数与包围盒尺寸。 */
export function computeModelStats(root: THREE.Object3D): ModelStats {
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
