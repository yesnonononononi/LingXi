<script setup lang="ts">
/**
 * 远端后端目录树浏览器：读取后端所在机器上的目录（`/workspace/browse`）。
 *
 * <p>「新建项目」与宿主目录选择能力共用这一份远端选择 UI：选中路径经 `v-model` 交给调用方，
 * 树本身的状态（起点加载、展开、重试、加载更多）全部收在组件内部。</p>
 *
 * <p>树在挂载时拉起点目录——弹窗内容随 `LxModal` 的 `open` 卸载重建，每次打开都是一次新的挂载，
 * 所以不需要「关闭再打开时丢弃上一轮迟到响应」的序号守卫。</p>
 */
import {onMounted, ref} from 'vue';
import {t} from '../../i18n';
import {isOk} from '../../utils/api';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {WorkspaceAPI} from '../../services/workspace';
import RemoteDirectoryTreeNode, {type DirectoryTreeNode} from './RemoteDirectoryTreeNode.vue';

const props = defineProps<{
  modelValue: string;
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', value: string): void;
}>();

const rootNodes = ref<DirectoryTreeNode[]>([]);
const rootLoading = ref(false);
const rootError = ref('');

function makeTreeNode(path: string, name: string, hint = ''): DirectoryTreeNode {
  return {
    path,
    name,
    hint,
    expanded: false,
    loaded: false,
    loading: false,
    loadingMore: false,
    error: '',
    children: [],
    hasMore: false,
    capped: false,
  };
}

/** 载入起点目录（后端主目录 + 文件系统根），若存在主目录则自动展开第一层。 */
async function loadRoots(): Promise<void> {
  rootLoading.value = true;
  rootError.value = '';
  try {
    const result = await WorkspaceAPI.browse(null);
    if (!isOk(result.code) || !result.data) {
      rootError.value = result.errMsg || t('chat.workspace.browseFailed');
      return;
    }
    const view = result.data;
    const nodes: DirectoryTreeNode[] = [];
    if (view.home) {
      nodes.push(makeTreeNode(view.home, t('chat.workspace.backendHome'), view.home));
    }
    for (const root of view.roots ?? []) {
      if (root && root !== view.home) {
        nodes.push(makeTreeNode(root, root));
      }
    }
    rootNodes.value = nodes;
    if (view.home && nodes.length > 0) {
      emit('update:modelValue', nodes[0].path);
      nodes[0].expanded = true;
      void loadChildren(nodes[0]);
    }
  } catch (err) {
    rootError.value = resolveUserFacingMessage(err, t('chat.workspace.browseFailed'));
  } finally {
    rootLoading.value = false;
  }
}

function toggleNode(node: DirectoryTreeNode): void {
  emit('update:modelValue', node.path);
  node.expanded = !node.expanded;
  if (node.expanded && !node.loaded && !node.loading) {
    void loadChildren(node);
  }
}

async function loadChildren(node: DirectoryTreeNode): Promise<void> {
  node.loading = true;
  node.error = '';
  try {
    const result = await WorkspaceAPI.browse(node.path, 0);
    if (!isOk(result.code) || !result.data) {
      node.error = result.errMsg || t('chat.workspace.browseFailed');
      return;
    }
    node.children = (result.data.entries ?? []).map(entry => makeTreeNode(entry.path, entry.name));
    node.hasMore = Boolean(result.data.hasMore);
    node.capped = Boolean(result.data.capped);
    node.loaded = true;
  } catch (err) {
    node.error = resolveUserFacingMessage(err, t('chat.workspace.browseFailed'));
  } finally {
    node.loading = false;
  }
}

function retryNode(node: DirectoryTreeNode): void {
  node.expanded = true;
  void loadChildren(node);
}

async function loadMoreNode(node: DirectoryTreeNode): Promise<void> {
  if (node.loadingMore || node.loading) return;
  node.loadingMore = true;
  try {
    const result = await WorkspaceAPI.browse(node.path, node.children.length);
    if (isOk(result.code) && result.data) {
      const next = (result.data.entries ?? []).map(entry => makeTreeNode(entry.path, entry.name));
      node.children = [...node.children, ...next];
      node.hasMore = Boolean(result.data.hasMore);
      node.capped = Boolean(result.data.capped);
    } else {
      node.error = result.errMsg || t('chat.workspace.browseFailed');
    }
  } catch (err) {
    node.error = resolveUserFacingMessage(err, t('chat.workspace.browseFailed'));
  } finally {
    node.loadingMore = false;
  }
}

onMounted(() => {
  void loadRoots();
});
</script>

<template>
  <div class="rdb">
    <div
      class="rdb-card"
      :class="props.isDark ? 'bg-lx-canvas-subtle border-lx-border-subtle' : 'bg-lx-surface border-lx-border shadow-lx-1'"
    >
      <div v-if="rootLoading" class="px-2 py-2 text-xs text-lx-muted">
        {{ t('chat.workspace.browseLoading') }}
      </div>
      <div v-else-if="rootError" class="flex items-center gap-2 px-2 py-2 text-xs text-lx-danger">
        <span class="flex-1 truncate" :title="rootError">{{ rootError }}</span>
        <button
          type="button"
          class="px-2 py-0.5 rounded border border-lx-danger-border transition cursor-pointer hover:bg-lx-danger-soft"
          @click="loadRoots"
        >
          {{ t('chat.workspace.retry') }}
        </button>
      </div>
      <ul v-else class="rdb-root-list">
        <RemoteDirectoryTreeNode
          v-for="node in rootNodes"
          :key="node.path"
          :node="node"
          :selected-path="props.modelValue"
          :is-root="true"
          @toggle="toggleNode"
          @retry="retryNode"
          @load-more="loadMoreNode"
        />
      </ul>
    </div>

    <p v-if="props.modelValue" class="text-xs font-mono truncate text-lx-tertiary" :title="props.modelValue">
      {{ t('chat.workspace.currentSelection') }}: {{ props.modelValue }}
    </p>
  </div>
</template>

<style scoped>
.rdb {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}

.rdb-card {
  border-width: 1px;
  border-style: solid;
  border-radius: 8px;
  padding: 16px 20px;
  height: 420px;
  overflow: auto;
}

.rdb-root-list {
  list-style: none;
  padding: 0;
  margin: 0;
}
</style>
