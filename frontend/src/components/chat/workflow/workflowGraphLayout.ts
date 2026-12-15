import type {WorkflowGraphNode} from '../../../types/workflow';

/**
 * 工作流画布的工程蓝图几何与正交路由计算（纯函数）。
 *
 * <p>卡片尺寸与端口比例是画布与 SVG 连线的单一真源，避免卡片尺寸变化导致端口脱靶。</p>
 */

/** 节点卡片宽度（px）。 */
export const WORKFLOW_NODE_WIDTH = 228;

/** 节点卡片高度（px）。 */
export const WORKFLOW_NODE_HEIGHT = 124;

/** 端口在节点高度上的纵向比例：左入 50%，右上成功 36%，右下失败 72%。 */
export const INPUT_PORT_RATIO = 0.5;
export const SUCCESS_PORT_RATIO = 0.36;
export const FAIL_PORT_RATIO = 0.72;

/** 画布世界在最远元素之外留出的空白（px）。 */
const CANVAS_MARGIN = 72;

/** 新增节点按三列排开，给水平正交连线与底部回环槽道留出空间。 */
const PLACE_COLUMNS = 3;
const PLACE_ORIGIN_X = 36;
const PLACE_ORIGIN_Y = 44;
const PLACE_SPACING_X = WORKFLOW_NODE_WIDTH + 88;
const PLACE_SPACING_Y = WORKFLOW_NODE_HEIGHT + 64;

/** 连线的跳转分支。 */
export type WorkflowEdgeBranch = 'success' | 'fail';

/** 一条待渲染的蓝图正交连线。 */
export interface WorkflowGraphEdge {
  key: string;
  /** SVG `path d` */
  d: string;
  branch: WorkflowEdgeBranch;
  /** 运行态里当前推进落在这条边上（目标节点正在执行） */
  active: boolean;
  /** 「成功 / 失败」语义胶囊中心横坐标 */
  labelX: number;
  /** 「成功 / 失败」语义胶囊中心纵坐标 */
  labelY: number;
  /** 是否为回头连线（如失败回退上游节点） */
  backward: boolean;
}

/** 画布世界的宽高（px）。 */
export interface WorkflowGraphSize {
  width: number;
  height: number;
}

/**
 * 第 `index` 个节点的默认落点。
 *
 * @param index 该节点在节点集合里的下标（从 0 起）
 * @returns 画布世界坐标
 */
export function placeWorkflowNode(index: number): {posX: number; posY: number} {
  const column = index % PLACE_COLUMNS;
  const row = Math.floor(index / PLACE_COLUMNS);
  return {
    posX: PLACE_ORIGIN_X + column * PLACE_SPACING_X,
    posY: PLACE_ORIGIN_Y + row * PLACE_SPACING_Y,
  };
}

/**
 * 画布世界尺寸：同时包住节点卡片与绕底回环槽道。
 *
 * @param nodes 当前画布节点
 * @param edges 当前画布连线（可选）
 * @returns 宽高（px）
 */
export function measureWorkflowGraph(
  nodes: readonly WorkflowGraphNode[],
  edges: readonly WorkflowGraphEdge[] = [],
): WorkflowGraphSize {
  let right = 0;
  let bottom = 0;
  for (const node of nodes) {
    right = Math.max(right, node.posX + WORKFLOW_NODE_WIDTH);
    bottom = Math.max(bottom, node.posY + WORKFLOW_NODE_HEIGHT);
  }
  for (const edge of edges) {
    right = Math.max(right, edge.labelX + 36);
    bottom = Math.max(bottom, edge.labelY + 24);
  }
  return {width: right + CANVAS_MARGIN, height: bottom + CANVAS_MARGIN};
}

/**
 * 由节点集合算出全部工程蓝图正交连线。
 *
 * <p>正向边走圆角正交折线；目标在右侧阈值以内或左侧的回环边统一按序分道绕过全部节点底沿，
 * 避免穿过卡片主体并防止多条回环重叠。</p>
 *
 * @param nodes 当前画布节点
 * @returns 连线列表
 */
export function buildWorkflowEdges(nodes: readonly WorkflowGraphNode[]): WorkflowGraphEdge[] {
  const byTemplateNodeId = new Map<string, WorkflowGraphNode>();
  let maxNodeBottom = 0;
  for (const node of nodes) {
    byTemplateNodeId.set(node.templateNodeId, node);
    maxNodeBottom = Math.max(maxNodeBottom, node.posY + WORKFLOW_NODE_HEIGHT);
  }

  const edges: WorkflowGraphEdge[] = [];
  let backwardLane = 0;
  for (const source of nodes) {
    const branches: ReadonlyArray<{branch: WorkflowEdgeBranch; targetId: string | null}> = [
      {branch: 'success', targetId: source.nextIdIfSuccess},
      {branch: 'fail', targetId: source.nextIdIfFail},
    ];
    for (const {branch, targetId} of branches) {
      if (!targetId) continue;
      const target = byTemplateNodeId.get(targetId);
      if (!target) continue;
      const geometry = routeEdge(source, target, branch, maxNodeBottom, backwardLane);
      if (geometry.backward) backwardLane += 1;
      edges.push({
        key: `${source.key}:${branch}`,
        branch,
        active: target.status === 'RUNNING',
        ...geometry,
      });
    }
  }
  return edges;
}

function routeEdge(
  source: WorkflowGraphNode,
  target: WorkflowGraphNode,
  branch: WorkflowEdgeBranch,
  maxNodeBottom: number,
  backwardLane: number,
): Omit<WorkflowGraphEdge, 'key' | 'branch' | 'active'> {
  const ratio = branch === 'success' ? SUCCESS_PORT_RATIO : FAIL_PORT_RATIO;
  const startX = source.posX + WORKFLOW_NODE_WIDTH;
  const startY = source.posY + WORKFLOW_NODE_HEIGHT * ratio;
  const endX = target.posX;
  const endY = target.posY + WORKFLOW_NODE_HEIGHT * INPUT_PORT_RATIO;
  const backward = endX <= startX + 20;

  if (!backward) {
    if (Math.abs(endY - startY) < 6) {
      return {
        d: `M ${startX} ${startY} L ${endX} ${endY}`,
        labelX: (startX + endX) / 2,
        labelY: startY - 12,
        backward: false,
      };
    }
    const midX = startX + Math.max(24, (endX - startX) * 0.5);
    const radius = Math.min(8, Math.abs(endY - startY) / 2, Math.abs(endX - startX) / 4);
    const dirY = endY > startY ? 1 : -1;
    return {
      d: [
        `M ${startX} ${startY}`,
        `L ${midX - radius} ${startY}`,
        `Q ${midX} ${startY} ${midX} ${startY + dirY * radius}`,
        `L ${midX} ${endY - dirY * radius}`,
        `Q ${midX} ${endY} ${midX + radius} ${endY}`,
        `L ${endX} ${endY}`,
      ].join(' '),
      labelX: midX,
      labelY: (startY + endY) / 2,
      backward: false,
    };
  }

  const outX = startX + 22;
  const inX = Math.max(8, endX - 22);
  const laneY = maxNodeBottom + 36 + backwardLane * 32;
  return {
    d: `M ${startX} ${startY} L ${outX} ${startY} L ${outX} ${laneY} L ${inX} ${laneY} L ${inX} ${endY} L ${endX} ${endY}`,
    labelX: (outX + inX) / 2,
    labelY: laneY,
    backward: true,
  };
}
