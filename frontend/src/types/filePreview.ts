import type {InjectionKey} from 'vue';

/** 一次编辑的定位信息：差异与撤销都要按 (executionId, recordId) 取记录。 */
export interface FilePreviewEditRef {
  executionId: string;
  recordId: string;
}

/** Git 分支差异定位：由当前分支改动清单点开时携带。 */
export interface FilePreviewGitDiffRef {
  cwd: string;
  filePath: string;
  scope: 'unstaged' | 'staged' | 'all';
  /** 可选基线引用（如 `origin/main`）；缺省按 HEAD 对比。 */
  baseRef?: string;
  /** 状态刷新序号：同文件同 scope 再次点开或暂存态变更时用于重拉最新补丁。 */
  revision?: number;
}

/** 打开预览后要定位到的行：`line` 是目标行号（1 起），`seq` 是请求序号。 */
/**
 * diff 侧栏「文件 review 列表」的一行。
 *
 * <p>由轮次改动清单投影而来（见 `utils/turnFileChanges.toReviewFiles`）。面板只负责展示与切换，
 * 不在这里重算增删：净改动的口径在后端。</p>
 */
export interface FilePreviewReviewFile {
  /** 文件路径，与打开预览时的 `path` 同源，用来判「哪一行是当前这栏」。 */
  path: string;
  /** 文件名（路径末段），列表主文案。 */
  name: string;
  /** 所在目录，副文案；根级文件为空串。 */
  dir: string;
  plusLines: number;
  minusLines: number;
  edits: number;
  created: boolean;
  /** 该文件已不在磁盘上：仍列在本轮清单里，只把标记摆出来（与对话里清单同口径）。 */
  deleted: boolean;
  /** 切到该文件差异所需的记录定位；缺失表示这一行不可按编辑记录切换。 */
  edit: FilePreviewEditRef | null;
  /** 切到该文件 Git 差异所需的定位；由分支改动清单投影时携带。 */
  gitDiff?: FilePreviewGitDiffRef | null;
}

/**
 * 「同轮改动」上下文：这份差异是从哪一份清单点进来的。
 *
 * <p>只带清单本身、不带轮次标识 —— 面板不按轮次发请求，切换文件用的仍是每一行自己的记录定位。</p>
 */
export interface FilePreviewReview {
  files: FilePreviewReviewFile[];
}
/**
 * 打开文件预览的触发来源。
 *
 * <p>用于区分不同入口的定位展示策略：例如来自正文超链接（`link`）或行评论（`lineReview`）
 * 的带区间跳转，会在代码视图对该区间保持浅色常亮。</p>
 */
export type FilePreviewSource = 'link' | 'lineReview';

export interface FilePreviewLineAnchor {
  line: number;
  /** 行区间末行（1 起，含）；缺省或等于 `line` 时仅定位单行。 */
  endLine?: number;
  /** 触发本次定位的来源；带区间的 `link` / `lineReview` 跳转会常亮该区间。 */
  source?: FilePreviewSource;
  seq: number;
}

/**
 * 「打开文件预览」的入参。
 *
 * <p>用对象而不是位置参数：行号、编辑上下文都是可选的，位置参数一长就得写
 * `openFilePreview(sessionId, path, undefined, 34)`，漏一个就静默错位。</p>
 */
export interface FilePreviewOpenRequest {
  /** 解析工作区用的会话；绝对路径不需要，可省略。 */
  sessionId?: string | number;
  /** 文件路径：本机绝对路径，或相对会话工作目录的路径。 */
  path: string;
  /** 由编辑工具行打开时携带；缺失表示「只是看文件」，面板不提供差异与撤销。 */
  edit?: FilePreviewEditRef;
  /** 由分支改动清单打开时携带；提供工作区/暂存区 Git 差异视图。 */
  gitDiff?: FilePreviewGitDiffRef;
  /** 同轮改动清单；携带时差异视图右侧列出本轮所有改动文件，点行直接切换。 */
  review?: FilePreviewReview;
  /** 打开后定位到的行号（1 起）；缺省只打开文件不定位。 */
  line?: number;
  /** 行区间末行（1 起，含）；大于 `line` 且来自跳转链接/行评论时整段浅色常亮。 */
  endLine?: number;
  /** 触发打开的来源。 */
  source?: FilePreviewSource;
}

export interface FilePreviewRequest {
  sessionId?: string;
  workspaceId?: string;
  path: string;
  baseUrl?: string;
  watchKey: string;
  watch?: boolean;
  /** 由编辑工具行打开时携带；缺失表示「只是看文件」，面板不提供差异与撤销。 */
  edit?: FilePreviewEditRef;
  /** 由分支改动清单打开时携带（渲染态）；不参与跨进程读文件调用。 */
  gitDiff?: FilePreviewGitDiffRef;
  /** 同轮改动清单（渲染态）；不参与任何跨进程调用。 */
  review?: FilePreviewReview;
}

/**
 * 交给主进程的读文件入参：<b>只含主进程真正用得上的字段</b>。
 *
 * <p>{@code edit}、{@code gitDiff} 与 {@code review} 是渲染进程的展示状态，主进程根本不读。它们留在这里有两个害处：
 * 一来是跨界载荷里的无用数据，二来——这才是真踩过的坑——Vue 的 {@code ref} 会把嵌套对象
 * 变成响应式 Proxy，而 V8 结构化克隆<b>拒收 Proxy</b>，IPC 直接报
 * {@code An object could not be cloned.}。所以跨界一律走白名单，不做整对象透传。</p>
 */
export type FilePreviewIpcRequest = Omit<FilePreviewRequest, 'edit' | 'gitDiff' | 'review'>;
/**
 * 「在系统文件管理器中定位」的入参。
 *
 * <p>这条通道只解析物理路径再把所在目录交给系统：既不读文件内容，也不订阅变更，
 * 所以没有 `watchKey` —— 硬塞一个空串只会让人以为它有用。</p>
 */
export type RevealFileRequest = Pick<FilePreviewRequest, 'path' | 'sessionId' | 'baseUrl'>;

/** 工作区目录树的一个子项：路径一律是相对工作区根的正斜杠形式。 */
export interface WorkspaceDirEntry {
  name: string;
  path: string;
  dir: boolean;
}

/** 列目录的一页结果；`total` 是可浏览总数，`hasMore` 还有下一页，`capped` 说明目录过大只列了前 N 条。 */
export interface WorkspaceDirListing {
  path: string;
  entries: WorkspaceDirEntry[];
  total: number;
  hasMore: boolean;
  capped: boolean;
}

/** 列目录 / 搜索的共同入参：解析工作区靠 sessionId，`path` 是相对工作区的目录。 */
export interface WorkspaceDirRequest {
  sessionId: string;
  baseUrl: string;
  path: string;
  /** 从第几条开始取，用于「显示更多」；缺省 0。 */
  offset?: number;
}

export interface WorkspaceSearchRequest {
  sessionId?: string;
  workspaceId?: string;
  baseUrl: string;
  keyword: string;
}

export interface WorkspaceSearchResult {
  results: WorkspaceDirEntry[];
  /** 命中数达到上限被截断。 */
  truncated: boolean;
  /** 时间预算用尽，结果可能不全。 */
  partial: boolean;
}

/** L1 按需代码定义查找入参（`Ctrl+B` / `Ctrl+Click`）。 */
export interface CodeDefinitionRequest {
  sessionId?: string;
  workspaceId?: string;
  baseUrl?: string;
  workspaceDir?: string;
  currentFilePath: string;
  symbol?: string;
  importHints?: string[];
  directImportPath?: string;
  /** 光标处符号是否处于调用形态（后紧跟 `(`），用于优先匹配函数/方法定义。 */
  isCall?: boolean;
}

/** 单条代码定义候选结果。 */
export interface CodeDefinitionHit {
  /** 目标文件绝对路径（正斜杠）。 */
  path: string;
  /** 相对工作区路径（用于候选列表展示）。 */
  relativePath: string;
  /** 定义所在行号（1 起）。 */
  line: number;
  /** 定义行代码摘要。 */
  preview: string;
  /** 排序权重（越大越靠前）。 */
  score: number;
}

export interface CodeDefinitionResult {
  items: CodeDefinitionHit[];
  truncated: boolean;
  partial: boolean;
}

export interface MentionFileReadRequest {
  sessionId?: string;
  workspaceId?: string;
  baseUrl: string;
  path: string;
}

export interface SessionAttachmentOpenRequest {
  sessionId: string | number;
  attachmentId: string;
  name?: string;
  extension?: string;
  baseUrl?: string;
}

export interface SessionAttachmentOpenResult {
  revealed: boolean;
  path?: string;
}

export interface WorkspaceAttachmentReadResult {
  path: string;
  name: string;
  size: number;
  bytes: Uint8Array;
}

export interface WorkspaceImageReadResult {
  path: string;
  name: string;
  mime: string;
  size: number;
  bytes: Uint8Array;
}

/**
 * 文本预览结果：源码、差异、Markdown 三档消费的都是这一段。
 *
 * <p>`kind` 是判别位而不是可有可无的标记：面板、`CodePreview`、插件工作区读取都按它分派，
 * 加一种新的文件形态（PDF/音视频）只需扩这个联合，不用在模板里再堆 `v-if`。</p>
 */
export interface FileTextPreviewData {
  kind: 'text';
  path: string;
  content: string;
  encoding: string;
  size: number;
  truncated: boolean;
  watchId?: string;
}

/** 主进程读出来的图片：跨进程带的是原始字节，渲染侧转 blob URL 后即丢弃。 */
export interface FileImagePreviewPayload {
  kind: 'image';
  path: string;
  mime: string;
  size: number;
  bytes: Uint8Array;
  watchId?: string;
}

/**
 * 面板持有的图片预览：字节已换成 blob URL。
 *
 * <p>URL 由 `useFilePreview` 创建，也必须由它 revoke（关闭标签、重读、卸载三处），
 * 否则每开一张图就漏一块内存。</p>
 */
export interface FileImagePreviewData {
  kind: 'image';
  path: string;
  mime: string;
  size: number;
  objectUrl: string;
  watchId?: string;
}

/** 跨进程原样返回的读文件结果。 */
export type FilePreviewPayload = FileTextPreviewData | FileImagePreviewPayload;

/** 面板里持有的读文件结果。 */
export type FilePreviewData = FileTextPreviewData | FileImagePreviewData;

export type NativeFileResult<T> = { ok: true; data: T } | { ok: false; error: string };

/** 变更审查共享标签的固定 ID：同轮/分支改动列表切换文件时动态复用此单一标签。 */
export const FILE_PREVIEW_REVIEW_TAB_ID = 'review';

export interface FilePreviewTab {
  id: string;
  request: FilePreviewRequest;
  name: string;
  data?: FilePreviewData;
  loading: boolean;
  error: string;
  /**
   * 行定位请求。属于渲染态而不是读文件请求：主进程只读整个文件，定位完全在面板里完成。
   *
   * <p>`seq` 每次打开自增 —— 重复点同一个链接也要能再次滚回那一行。</p>
   */
  lineAnchor?: FilePreviewLineAnchor;
}

/**
 * 「打开文件预览」注入通道。
 *
 * <p>只有编辑工具行会带 {@code edit}：面板据此提供差异视图与撤销。读文件、本地文件链接、
 * 日志跳转都不带，行为与之前完全一致。</p>
 */
export const FILE_PREVIEW_KEY: InjectionKey<(request: FilePreviewOpenRequest) => void> =
  Symbol('file-preview');

/**
 * 渲染态请求 → 跨进程载荷：逐字段白名单，不做整对象透传。
 *
 * <p>不能写成 {@code {...request}}：那是浅拷贝，嵌套的 {@code edit} 依旧是响应式 Proxy，
 * 结构化克隆会以 {@code An object could not be cloned.} 拒绝。也不能指望 {@code structuredClone}
 * 兜底 —— 它对 Proxy 同样报错。显式挑字段是唯一稳的写法。</p>
 */
export function toFilePreviewIpcRequest(request: FilePreviewRequest): FilePreviewIpcRequest {
  return {
    sessionId: request.sessionId,
    path: request.path,
    baseUrl: request.baseUrl,
    watchKey: request.watchKey
  };
}
