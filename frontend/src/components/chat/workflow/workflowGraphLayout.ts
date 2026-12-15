import type {WorkflowGraphNode} from '../../../types/workflow';

/**
 * 工作流画布的几何与连线路径计算（纯函数）。
 *
 * <p>卡片尺寸是**固定值**：连线端点要按它算，卡片随内容变高就会让边脱靶。因此尺寸常量在此导出，
 * 节点卡片与新增节点的排布共用同一份，不在样式里另写一套魔数。</p>
 */

/** 节点卡片宽度（px）。 */
export const WORKFLOW_NODE_WIDTH = 208;

/** 节点卡片高度（px）。 */
export const WORKFLOW_NODE_HEIGHT = 84;

/** 画布世界在最后一个节点之后留出的空白（px）：滚动到底时节点不贴边。 */
const CANVAS_MARGIN = 64;

/** 新增节点按两列成行往下排（画布世界坐标）。 */
const PLACE_COLUMNS = 2;
const PLACE_ORIGIN_X = 24;
const PLACE_ORIGIN_Y = 24;
const PLACE_SPACING_X = WORKFLOW_NODE_WIDTH + 56;
const PLACE_SPACING_Y = WORKFLOW_NODE_HEIGHT + 56;

/** 成功边从卡片右侧 34% 高度出，失败边从 72% 出：两条边同源时不叠在一起。 */
const SUCCESS_PORT_RATIO = 0.34;
const FAIL_PORT_RATIO = 0.72;

/** 连线的跳转分支。 */
export type WorkflowEdgeBranch = 'success' | 'fail';

/** 一条待渲染的连线。 */
export interface WorkflowGraphEdge {
  key: string;
  /** SVG `path d` */
  d: string;
  branch: WorkflowEdgeBranch;
  /** 运行态里当前推进落在这条边上（目标节点正在执行） */
  active: boolean;
}

/** 画布世界的宽高（px）。 */
export interface WorkflowGraphSize {
  width: number;
  height: number;
}

/**
 * 第 `index` 个节点的落点。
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
 * 画布世界尺寸：按最右/最下的节点算，节点被拖远时滚动范围跟着长出来。
 *
 * @param nodes 当前画布节点
 * @returns 宽高（px）
 */
export function measureWorkflowGraph(nodes: readonly WorkflowGraphNode[]): WorkflowGraphSize {
  let right = 0;
  let bottom = 0;
  for (const node of nodes) {
    right = Math.max(right, node.posX + WORKFLOW_NODE_WIDTH);
    bottom = Math.max(bottom, node.posY + WORKFLOW_NODE_HEIGHT);
  }
  return {width: right + CANVAS_MARGIN, height: bottom + CANVAS_MARGIN};
}

/**
 * 由节点集合算出全部连线。
 *
 * <p>后继字段保留**模板节点 id**（运行态亦然），因此连接目标一律按 `templateNodeId` 查。
 * 目标不存在时不出边：悬空指针本就被后端保存校验挡住，这里只负责不画错。</p>
 *
 * @param nodes 当前画布节点
 * @returns 连线列表（先成功边、后失败边，按节点顺序）
 */
export function buildWorkflowEdges(nodes: readonly WorkflowGraphNode[]): WorkflowGraphEdge[] {
  const byTemplateNodeId = new Map<string, WorkflowGraphNode>();
  for (const node of nodes) {
    byTemplateNodeId.set(node.templateNodeId, node);
  }

  const edges: WorkflowGraphEdge[] = [];
  for (const source of nodes) {
    const branches: ReadonlyArray<{branch: WorkflowEdgeBranch; targetId: string | null}> = [
      {branch: 'success', targetId: source.nextIdIfSuccess},
      {branch: 'fail', targetId: source.nextIdIfFail},
    ];
    for (const {branch, targetId} of branches) {
      if (!targetId) continue;
      const target = byTemplateNodeId.get(targetId);
      if (!target) continue;
      edges.push({
        key: `${source.key}:${branch}`,
        d: edgePath(source, target, branch),
        branch,
        active: target.status === 'RUNNING',
      });
    }
  }
  return edges;
}

/** 三次贝塞尔：出点朝右、入点朝左，回头边（目标在左侧）也能读出走向。 */
function edgePath(source: WorkflowGraphNode, target: WorkflowGraphNode, branch: WorkflowEdgeBranch): string {
  const ratio = branch === 'success' ? SUCCESS_PORT_RATIO : FAIL_PORT_RATIO;
  const startX = source.posX + WORKFLOW_NODE_WIDTH;
  const startY = source.posY + WORKFLOW_NODE_HEIGHT * ratio;
  const endX = target.posX;
  const endY = target.posY + WORKFLOW_NODE_HEIGHT / 2;
  const bend = Math.min(Math.max(Math.abs(endX - startX) * 0.5, 28), 90);
  return `M ${startX} ${startY} C ${startX + bend} ${startY}, ${endX - bend} ${endY}, ${endX} ${endY}`;
}
