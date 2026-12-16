import type {WorkflowGraphNode} from '../../../types/workflow';

/**
 * 工作流画布的工程蓝图几何与正交路由计算（纯函数）。
 *
 * <p>卡片尺寸与端口偏移是画布与 SVG 连线的单一真源，避免卡片尺寸变化导致端口脱靶。</p>
 */

/** 节点卡片宽度（px）。 */
export const WORKFLOW_NODE_WIDTH = 256;

/** 节点卡片高度（px）。 */
export const WORKFLOW_NODE_HEIGHT = 120;

/** 端口在节点顶边起算的纵向偏移（px）：左入 60、右出成功 48 / 失败 88。 */
export const INPUT_PORT_Y = 60;
export const SUCCESS_PORT_Y = 48;
export const FAIL_PORT_Y = 88;

/** 包围盒在内容之外留出的空白（px）。 */
const CANVAS_MARGIN = 72;

/** 新增节点按三列排开，给水平正交连线与底部回环槽道留出空间。 */
const PLACE_COLUMNS = 3;
const PLACE_ORIGIN_X = 36;
const PLACE_ORIGIN_Y = 44;
const PLACE_SPACING_X = WORKFLOW_NODE_WIDTH + 72;
const PLACE_SPACING_Y = WORKFLOW_NODE_HEIGHT + 60;

/** 连线的跳转分支。 */
export type WorkflowEdgeBranch = 'success' | 'fail';

/** 一条待渲染的蓝图正交连线。 */
export interface WorkflowGraphEdge {
  key: string;
  /** SVG `path d` */
  d: string;
  branch: WorkflowEdgeBranch;
  /** 运行态里当前推进落在这条边上（来源按该分支出边，且目标正在执行） */
  active: boolean;
  /** 路由中点横坐标（画布世界尺寸包住回环槽道用） */
  labelX: number;
  /** 路由中点纵坐标（同上） */
  labelY: number;
  /** 是否为回头连线（如失败回退上游节点） */
  backward: boolean;
}

/** 画布内容包围盒（px）：minX/minY 是世界坐标里的左上角，宽高含两侧留白。 */
export interface WorkflowGraphBounds {
  minX: number;
  minY: number;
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
 * 画布内容的包围盒：同时包住节点卡片与绕底回环槽道。
 *
 * <p>世界坐标没有下界，节点可以被拖到原点左上方，所以包围盒参与负向极值，
 * 平移归位才能把整张图算进去。</p>
 *
 * @param nodes 当前画布节点
 * @param edges 当前画布连线（可选）
 * @returns 包围盒（px）
 */
export function measureWorkflowGraph(
  nodes: readonly WorkflowGraphNode[],
  edges: readonly WorkflowGraphEdge[] = [],
): WorkflowGraphBounds {
  let left = 0;
  let top = 0;
  let right = 0;
  let bottom = 0;
  for (const node of nodes) {
    left = Math.min(left, node.posX);
    top = Math.min(top, node.posY);
    right = Math.max(right, node.posX + WORKFLOW_NODE_WIDTH);
    bottom = Math.max(bottom, node.posY + WORKFLOW_NODE_HEIGHT);
  }
  for (const edge of edges) {
    right = Math.max(right, edge.labelX + 36);
    bottom = Math.max(bottom, edge.labelY + 24);
  }
  return {
    minX: left - CANVAS_MARGIN,
    minY: top - CANVAS_MARGIN,
    width: right - left + CANVAS_MARGIN * 2,
    height: bottom - top + CANVAS_MARGIN * 2,
  };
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
        active: isEdgeActive(source, target, branch),
        ...geometry,
      });
    }
  }
  return edges;
}

/**
 * 运行态里这条边是否正在推进。
 *
 * <p>两个条件同时成立才亮：来源节点确实按这条分支出边（后端 `AgentFlowRouter` 只看来源成败，
 * 在 `nextIdIfSuccess` / `nextIdIfFail` 里二选一），且目标节点正处于执行态。以前只看目标 `RUNNING`，
 * 于是任一节点跑起来时，所有指向它的入边——包括从未被选中的失败分支——都会跟着闪。</p>
 */
function isEdgeActive(source: WorkflowGraphNode, target: WorkflowGraphNode, branch: WorkflowEdgeBranch): boolean {
  if (target.status !== 'RUNNING') return false;
  return branch === 'success' ? source.status === 'SUCCEEDED' : source.status === 'FAILED';
}

function routeEdge(
  source: WorkflowGraphNode,
  target: WorkflowGraphNode,
  branch: WorkflowEdgeBranch,
  maxNodeBottom: number,
  backwardLane: number,
): Omit<WorkflowGraphEdge, 'key' | 'branch' | 'active'> {
  const startX = source.posX + WORKFLOW_NODE_WIDTH;
  const startY = source.posY + (branch === 'success' ? SUCCESS_PORT_Y : FAIL_PORT_Y);
  const endX = target.posX;
  const endY = target.posY + INPUT_PORT_Y;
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
