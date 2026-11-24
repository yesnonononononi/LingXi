<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, ref} from 'vue';
import {hostContext} from './host';
import type {PreviewPanelOwner} from './contract';

/**
 * 设计原型画布（P1 精简版）。
 *
 * <p>这一版只验证契约跑得通：打开 → 编辑 → 落盘到工作区 → 外部改动自动重载 → 发给 AI → 应答 MCP。
 * 选中 / 拖拽 / 批注 / 版本这些交互仍在宿主画布里，等 P2 整块迁移。</p>
 */
const props = defineProps<PreviewPanelOwner>();

const STARTER_HTML = `<!doctype html>
<html lang="zh-CN">
<head><meta charset="utf-8" /><title>设计原型</title></head>
<body style="margin:0;font-family:system-ui;display:grid;place-items:center;min-height:100vh;background:#fff">
  <main style="text-align:center">
    <h1 style="font-size:32px;margin:0 0 8px">设计原型</h1>
    <p style="color:#666;margin:0">改右边源码，保存到 .lingxi/design/</p>
  </main>
</body>
</html>`;

type SaveStatus = 'unbound' | 'dirty' | 'saving' | 'saved' | 'error';
type ViewMode = 'preview' | 'code';

const fileName = ref(resolveInitialName());
const source = ref(resolveInitialContent());
const mode = ref<ViewMode>('preview');
const status = ref<SaveStatus>(source.value ? 'unbound' : 'unbound');
const error = ref('');
const boundPath = ref('');
let watchDispose: (() => void) | undefined;
let mcpDispose: (() => void) | undefined;
let sessionIdCache = '';

const statusText = computed(() => {
  if (status.value === 'saving') return '保存中…';
  if (status.value === 'dirty') return '有未保存改动';
  if (status.value === 'saved') return boundPath.value ? `已保存 · ${boundPath.value}` : '已保存';
  if (status.value === 'error') return error.value || '保存失败';
  return '未保存到工作区';
});

function resolveInitialName(): string {
  const data = props.tab?.data as {fileName?: string} | undefined;
  return data?.fileName || 'design-prototype';
}

function resolveInitialContent(): string {
  const data = props.tab?.data as {initialContent?: string} | undefined;
  return data?.initialContent || '';
}

/** 文件名 → 工作区路径：只保留主进程白名单允许的字符，避免「起个名字就写不进去」。 */
function buildDocumentPath(name: string): string {
  const base =
    (name || 'design-prototype')
      .replace(/\.html?$/i, '')
      .replace(/[^\w\u4e00-\u9fa5.-]+/g, '-')
      .replace(/^[.-]+/, '') || 'design-prototype';
  return `.lingxi/design/${base}.html`;
}

async function resolveSessionId(): Promise<string> {
  if (sessionIdCache) return sessionIdCache;
  const current = props.sessionId;
  if (current != null && current !== '') {
    sessionIdCache = String(current);
    return sessionIdCache;
  }
  const created = await props.ensureSession?.(fileName.value);
  if (created == null || created === '') throw new Error('请先创建会话，再把设计原型交给 AI');
  sessionIdCache = String(created);
  return sessionIdCache;
}

function useHostWorkspace() {
  const workspace = hostContext().workspace;
  if (!workspace) throw new Error('当前宿主未提供工作区能力（仅内置插件可用）');
  return workspace;
}

async function ensureWatch(): Promise<void> {
  if (watchDispose || !boundPath.value) return;
  const sessionId = await resolveSessionId();
  const watch = await useHostWorkspace().watchFile({sessionId, path: boundPath.value}, content => {
    // 自己刚写的也算「变更」，只把真正不同的内容当成外改，否则每次保存都会重载画布
    if (content === source.value) return;
    source.value = content;
    status.value = 'saved';
    error.value = '';
  });
  await restoreIfUnset(watch.content);
  watchDispose = watch.dispose;
}

async function restoreIfUnset(content: string): Promise<void> {
  if (!source.value && content) {
    source.value = content;
    status.value = 'saved';
  }
}

async function save(): Promise<void> {
  if (!source.value.trim()) {
    status.value = 'error';
    error.value = '设计原型内容不能为空';
    return;
  }
  status.value = 'saving';
  error.value = '';
  try {
    const sessionId = await resolveSessionId();
    if (!boundPath.value) boundPath.value = buildDocumentPath(fileName.value);
    await useHostWorkspace().writeDesignDocument({sessionId, path: boundPath.value, content: source.value});
    status.value = 'saved';
    await ensureWatch();
  } catch (err) {
    status.value = 'error';
    error.value = err instanceof Error ? err.message : '保存设计原型失败';
  }
}

function loadStarter(): void {
  source.value = STARTER_HTML;
  status.value = source.value ? 'dirty' : 'unbound';
  boundPath.value = '';
  watchDispose?.();
  watchDispose = undefined;
  mode.value = 'preview';
}

function handleInput(event: Event): void {
  source.value = (event.target as HTMLTextAreaElement).value;
  if (status.value !== 'saving') status.value = 'dirty';
}

function sendToChat(): void {
  const prompt = [
    `请基于这份设计原型（${fileName.value}）继续迭代。`,
    boundPath.value ? `文件：${boundPath.value}` : '（尚未保存到工作区）',
    '当前 HTML：',
    '```html',
    source.value,
    '```',
  ].join('\n');
  props.actions?.sendToChat({prompt, autoSend: true});
}

function respondToMcp(): void {
  const designCanvas = hostContext().designCanvas;
  if (!designCanvas) return;
  mcpDispose = designCanvas.onRequest(request => {
    try {
      if (request.action === 'get_state') {
        const includeHtml = Boolean(request.payload?.includeHtml);
        designCanvas.respond({
          requestId: request.requestId,
          ok: true,
          data: {
            active: true,
            fileName: fileName.value,
            boundPath: boundPath.value,
            html: includeHtml ? source.value : undefined,
          },
        });
        return;
      }
      designCanvas.respond({
        requestId: request.requestId,
        ok: false,
        error: `插件版画布暂不支持该动作: ${request.action}`,
      });
    } catch (err) {
      designCanvas.respond({
        requestId: request.requestId,
        ok: false,
        error: err instanceof Error ? err.message : '画布处理 MCP 请求失败',
      });
    }
  });
}

onMounted(() => {
  // 打开空画布时给一份可用骨架，省得用户面对一片空白不知道从哪改
  if (!source.value) loadStarter();
  respondToMcp();
  if (boundPath.value) void ensureWatch();
});

onBeforeUnmount(() => {
  watchDispose?.();
  watchDispose = undefined;
  mcpDispose?.();
  mcpDispose = undefined;
});
</script>

<template>
  <div :class="['design-plugin', $style.root, {'is-dark': props.isDark}]">
    <header :class="$style.toolbar">
      <input v-model="fileName" :class="$style.name" data-testid="design-plugin-name" aria-label="设计原型文件名" />
      <div :class="$style.modes">
        <button type="button" :class="[$style.btn, mode === 'preview' ? $style.btnOn : '']" @click="mode = 'preview'">预览</button>
        <button type="button" :class="[$style.btn, mode === 'code' ? $style.btnOn : '']" @click="mode = 'code'">源码</button>
      </div>
      <span :class="$style.spacer" />
      <button type="button" :class="$style.btn" data-testid="design-plugin-starter" @click="loadStarter">换成骨架</button>
      <button type="button" :class="$style.btn" data-testid="design-plugin-send" @click="sendToChat">发给 AI</button>
      <button type="button" :class="[$style.btn, $style.btnPrimary]" data-testid="design-plugin-save" @click="save">保存</button>
    </header>

    <div :class="$style.body">
      <iframe
        v-if="mode === 'preview'"
        :class="$style.frame"
        data-testid="design-plugin-frame"
        :srcdoc="source"
        sandbox="allow-same-origin"
        title="设计原型预览"
      />
      <textarea
        v-else
        :class="$style.code"
        data-testid="design-plugin-code"
        :value="source"
        spellcheck="false"
        aria-label="设计原型源码"
        @input="handleInput"
      />
    </div>

    <footer :class="$style.status" data-testid="design-plugin-status">{{ statusText }}</footer>
  </div>
</template>

<style module>
.root { display: flex; flex-direction: column; height: 100%; min-height: 0; background: var(--lx-surface, #fff); color: var(--lx-text-primary, #18181b); }
.toolbar { display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-bottom: 1px solid var(--lx-border-subtle, #e4e4e7); }
.name { flex: 0 1 220px; min-width: 0; padding: 4px 8px; border: 1px solid var(--lx-border-subtle, #e4e4e7); border-radius: 6px; background: transparent; color: inherit; font-size: 12px; }
.modes { display: flex; gap: 2px; }
.spacer { flex: 1 1 auto; }
.btn { padding: 4px 10px; border: 1px solid var(--lx-border-subtle, #e4e4e7); border-radius: 6px; background: transparent; color: inherit; font-size: 12px; cursor: pointer; }
.btnOn { background: var(--lx-surface-hover, #f4f4f5); font-weight: 600; }
.btnPrimary { background: var(--lx-accent, #2563eb); border-color: transparent; color: var(--lx-accent-contrast, #fff); }
.body { flex: 1 1 0%; min-height: 0; display: flex; }
.frame { flex: 1 1 0%; width: 100%; border: 0; background: #fff; }
.code { flex: 1 1 0%; width: 100%; border: 0; padding: 12px; resize: none; font-family: ui-monospace, monospace; font-size: 12px; line-height: 1.6; background: transparent; color: inherit; }
.status { padding: 6px 12px; border-top: 1px solid var(--lx-border-subtle, #e4e4e7); font-size: 11px; color: var(--lx-text-tertiary, #71717a); }
</style>
