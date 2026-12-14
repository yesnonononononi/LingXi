<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import type {WorkspaceRequest} from '../../types/chat';
import {extractLastSegment} from '../../utils/path';
import {isOk} from '../../utils/api';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {WorkspaceAPI} from '../../services/workspace';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';
import LxInput from '../common/LxInput.vue';
import RemoteDirectoryTreeNode, {type DirectoryTreeNode} from './RemoteDirectoryTreeNode.vue';

const props = defineProps<{
  isOpen: boolean;
  isDark?: boolean;
}>();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'save', data: WorkspaceRequest): void;
}>();

/** 面板样式；关闭策略交给 LxModal：本弹窗没有 Esc 关闭（沿用既有行为） */
const panelClass = computed(() =>
  [
    'w-full max-w-2xl rounded-2xl border p-6 transition-all shadow-2xl',
    isDark.value
      ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary-soft shadow-lx-3 backdrop-blur-2xl'
      : 'bg-lx-surface border-lx-border text-lx-primary-soft',
  ].join(' ')
);

const pathInput = ref('');
const errorMsg = ref('');
const showManualInput = ref(false);

/** 服务端目录树状态：本机桌面端在 useChatWorkspace 中直接拉起系统目录选择器，本弹窗专用于服务端目录浏览与手输路径。 */
const rootNodes = ref<DirectoryTreeNode[]>([]);
const rootLoading = ref(false);
const rootError = ref('');
/** 弹窗开关序号：关掉再打开时，上一轮迟到的请求不得回写当前树。 */
let openSeq = 0;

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

watch(
  () => props.isOpen,
  (open) => {
    if (!open) return;
    openSeq += 1;
    pathInput.value = '';
    errorMsg.value = '';
    showManualInput.value = false;
    rootNodes.value = [];
    rootError.value = '';
    void loadRoots();
  },
  { immediate: true }
);

/** 载入起点目录（后端主目录 + 文件系统根），若存在主目录则自动展开第一层。 */
async function loadRoots(): Promise<void> {
  const seq = openSeq;
  rootLoading.value = true;
  rootError.value = '';
  try {
    const result = await WorkspaceAPI.browse(null);
    if (seq !== openSeq) return;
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
      pathInput.value = nodes[0].path;
      nodes[0].expanded = true;
      void loadChildren(nodes[0]);
    }
  } catch (err) {
    if (seq !== openSeq) return;
    rootError.value = resolveUserFacingMessage(err, t('chat.workspace.browseFailed'));
  } finally {
    if (seq === openSeq) rootLoading.value = false;
  }
}

function toggleNode(node: DirectoryTreeNode): void {
  pathInput.value = node.path;
  node.expanded = !node.expanded;
  if (node.expanded && !node.loaded && !node.loading) {
    void loadChildren(node);
  }
}

async function loadChildren(node: DirectoryTreeNode): Promise<void> {
  const seq = openSeq;
  node.loading = true;
  node.error = '';
  try {
    const result = await WorkspaceAPI.browse(node.path, 0);
    if (seq !== openSeq) return;
    if (!isOk(result.code) || !result.data) {
      node.error = result.errMsg || t('chat.workspace.browseFailed');
      return;
    }
    node.children = (result.data.entries ?? []).map(entry => makeTreeNode(entry.path, entry.name));
    node.hasMore = Boolean(result.data.hasMore);
    node.capped = Boolean(result.data.capped);
    node.loaded = true;
  } catch (err) {
    if (seq !== openSeq) return;
    node.error = resolveUserFacingMessage(err, t('chat.workspace.browseFailed'));
  } finally {
    if (seq === openSeq) node.loading = false;
  }
}

function retryNode(node: DirectoryTreeNode): void {
  node.expanded = true;
  void loadChildren(node);
}

async function loadMoreNode(node: DirectoryTreeNode): Promise<void> {
  if (node.loadingMore || node.loading) return;
  const seq = openSeq;
  node.loadingMore = true;
  try {
    const result = await WorkspaceAPI.browse(node.path, node.children.length);
    if (seq !== openSeq) return;
    if (isOk(result.code) && result.data) {
      const next = (result.data.entries ?? []).map(entry => makeTreeNode(entry.path, entry.name));
      node.children = [...node.children, ...next];
      node.hasMore = Boolean(result.data.hasMore);
      node.capped = Boolean(result.data.capped);
    } else {
      node.error = result.errMsg || t('chat.workspace.browseFailed');
    }
  } catch (err) {
    if (seq !== openSeq) return;
    node.error = resolveUserFacingMessage(err, t('chat.workspace.browseFailed'));
  } finally {
    if (seq === openSeq) node.loadingMore = false;
  }
}

const handleSave = () => {
  errorMsg.value = '';
  const trimmedPath = pathInput.value.trim();
  if (!trimmedPath) {
    errorMsg.value = t('chat.workspace.errNoDir');
    return;
  }
  const folderName = extractLastSegment(trimmedPath);
  const finalName = folderName || t('session.workspace');

  emit('save', {
    name: finalName,
    hostDir: trimmedPath
  });
  emit('close');
};
</script>

<template>
  <LxModal
    :open="isOpen"
    overlay-class="z-50 bg-lx-surface-hover backdrop-blur-md animate-in fade-in duration-150"
    :panel-class="panelClass"
    :aria-label="t('chat.workspace.title')"
    :close-on-esc="false"
    @close="emit('close')"
  >
    <!-- 头部：标题与关闭按钮 -->
    <div class="flex items-center justify-between pb-3 border-b" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border/80'">
      <h3 class="text-base font-semibold flex items-center gap-2.5">
        <svg
          class="w-5 h-5 transition-transform"
          :class="isDark ? 'text-lx-primary' : 'text-lx-secondary'"
          fill="none"
          stroke="currentColor"
          viewBox="0 0 24 24"
        >
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
        </svg>
        <span :class="isDark ? 'text-lx-primary tracking-wide' : 'text-lx-primary'">{{ t('chat.workspace.title') }}</span>
      </h3>
      <button
        @click="emit('close')"
        class="p-1 rounded-lg text-lx-faint hover:text-lx-primary hover:bg-lx-surface-hover transition-colors cursor-pointer"
      >
        <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
        </svg>
      </button>
    </div>

    <!-- 内容区 -->
    <div class="mt-4 space-y-4 text-sm">
      <div v-if="errorMsg" class="p-2.5 rounded-xl bg-lx-danger/10 border border-lx-danger/30 text-lx-danger text-xs">
        {{ errorMsg }}
      </div>

      <!-- 后端目录树选择器（本机桌面端直接使用系统原生目录框，不进本弹窗） -->
      <div class="space-y-2.5">
        <p class="text-xs leading-relaxed" :class="isDark ? 'text-lx-muted' : 'text-lx-tertiary'">
          {{ t('chat.workspace.remoteHint') }}
        </p>

        <div
          class="ws-tree-card"
          :class="isDark ? 'bg-lx-canvas-subtle border-lx-border-subtle' : 'bg-lx-surface border-lx-border shadow-lx-1'"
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
          <ul v-else class="ws-tree-root-list">
            <RemoteDirectoryTreeNode
              v-for="node in rootNodes"
              :key="node.path"
              :node="node"
              :selected-path="pathInput"
              :is-root="true"
              @toggle="toggleNode"
              @retry="retryNode"
              @load-more="loadMoreNode"
            />
          </ul>
        </div>

        <p v-if="pathInput" class="text-xs font-mono truncate text-lx-tertiary" :title="pathInput">
          {{ t('chat.workspace.currentSelection') }}: {{ pathInput }}
        </p>
      </div>

      <!-- 高级折叠项：手动微调或输入路径（CSS Grid 渐入展开） -->
      <div class="pt-1">
        <button
          type="button"
          @click="showManualInput = !showManualInput"
          class="text-xs text-lx-muted hover:text-lx-secondary inline-flex items-center gap-1 transition cursor-pointer"
        >
          <span>{{ showManualInput ? t('chat.workspace.collapsePath') : t('chat.workspace.adjustPath') }}</span>
          <svg
            class="w-3.5 h-3.5 transition-transform duration-200"
            :class="showManualInput ? 'rotate-180' : ''"
            viewBox="0 0 20 20"
            fill="currentColor"
          >
            <path fill-rule="evenodd" d="M5.293 7.293a1 1 0 011.414 0L10 10.586l3.293-3.293a1 1 0 111.414 1.414l-4 4a1 1 0 01-1.414 0l-4-4a1 1 0 010-1.414z" clip-rule="evenodd" />
          </svg>
        </button>
        <div class="ws-manual-collapse" :class="{ 'is-open': showManualInput }">
          <div class="ws-manual-inner">
            <LxInput
              v-model="pathInput"
              @keyup.enter="handleSave"
              :placeholder="t('chat.workspace.pathPlaceholder')"
              class="w-full font-mono"
            />
          </div>
        </div>
      </div>
    </div>

    <!-- 底部操作按钮 -->
    <div class="mt-6 flex items-center justify-end pt-3 border-t" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border/80'">
      <div class="flex items-center gap-2">
        <button
          type="button"
          @click="emit('close')"
          :class="[
            'px-4 py-1.5 text-xs rounded-xl border transition cursor-pointer',
            isDark ? 'border-lx-border-subtle text-lx-tertiary hover:bg-lx-surface-hover' : 'border-lx-border-strong text-lx-tertiary hover:bg-lx-surface-sunken'
          ]"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          @click="handleSave"
          :disabled="!pathInput.trim()"
          class="px-4 py-1.5 text-xs rounded-xl font-medium transition cursor-pointer"
          :class="[
            isDark
              ? 'bg-lx-surface text-lx-primary hover:bg-lx-surface-active shadow-[0_0_20px_color-mix(in_srgb,var(--lx-text-primary)_30%,transparent)] disabled:opacity-30 disabled:pointer-events-none disabled:shadow-none'
              : 'bg-lx-surface text-lx-primary hover:bg-lx-surface-elevated disabled:opacity-40 disabled:pointer-events-none'
          ]"
        >
          {{ t('chat.workspace.createProject') }}
        </button>
      </div>
    </div>
  </LxModal>
</template>

<style scoped>
.ws-tree-card {
  border-width: 1px;
  border-style: solid;
  border-radius: 8px;
  padding: 16px 20px;
  height: 420px;
  overflow: auto;
}

.ws-tree-root-list {
  list-style: none;
  padding: 0;
  margin: 0;
}

.ws-manual-collapse {
  display: grid;
  grid-template-rows: 0fr;
  opacity: 0;
  margin-top: 0;
  transition: grid-template-rows 0.22s ease, opacity 0.2s ease, margin-top 0.22s ease;
}

.ws-manual-collapse.is-open {
  grid-template-rows: 1fr;
  opacity: 1;
  margin-top: 0.5rem;
}

.ws-manual-inner {
  overflow: hidden;
}
</style>
