<script setup lang="ts">
/**
 * 项目页面预览正文（阶段一）。
 *
 * <p>只负责渲染：地址输入、[打开]、[重新加载]、状态行、iframe。
 * 全部状态来自 {@link PROJECT_PAGE_PREVIEW_KEY} 注入的 composable（ChatView 持有的唯一真源），
 * 组件自身不持有地址或加载状态 —— 否则关掉面板再打开就会拿到两份不同的真相。</p>
 *
 * <p>iframe 的安全口径：</p>
 * <ul>
 *   <li>sandbox 只放行 allow-scripts / allow-same-origin / allow-forms / allow-modals：
 *       项目页面需要跑自己的脚本、读自己的同源资源、提交表单和调用 alert 类原生弹窗；
 *       但**不**给 allow-top-navigation（不能把 LingXi 主页面导航走）、
 *       不给 allow-popups（OAuth 弹窗阶段一不承诺）、不给 allow-downloads。</li>
 *   <li>referrerpolicy=no-referrer：不把 LingXi 的地址带给用户项目页面。</li>
 *   <li>不给页面任何 Node / Electron 能力：nodeIntegration 关闭由 BrowserWindow 决定，
 *       iframe 本身也没有 preload。</li>
 * </ul>
 */
import {computed, inject} from 'vue';
import {t} from '../../i18n';
import {useProjectPagePreview} from '../../composables/useProjectPagePreview';
import {PROJECT_PAGE_PREVIEW_KEY} from '../../types/projectPagePreview';

const injected = inject(PROJECT_PAGE_PREVIEW_KEY, null);
/**
 * 状态来源：正常场景由 ChatView provide 同一份；独立挂载（如冒烟用例只挂面板）时自建一份兜底实例，
 * 保证组件永远有可用状态，而不是抛错把整块面板拖死。
 */
const preview = injected ?? useProjectPagePreview();


const {
  addressInput,
  committedUrl,
  generation,
  loadState,
  addressError,
  statusText,
  diagnoseText,
  openAddress,
  updateAddress,
  reload,
  handleFrameLoad,
  channel,
  glide,
  switchChannel,
} = preview;

/** sandbox 白名单（顺序即语义，便于阅读）。 */
const FRAME_SANDBOX = 'allow-scripts allow-same-origin allow-forms allow-modals';

const frameTitle = computed(() => t('projectPagePreview.frameTitle'));
const editorFrameTitle = computed(() => t('glideEditor.editorFrameTitle'));

/** 状态行的样式档：超时/失败要显眼，加载中弱化。 */
const stateClass = computed(() => `state-${loadState.value}`);

/** 是否处于编辑通道：编辑态下浏览状态行让位给编辑状态行，两个 iframe 互斥渲染。 */
const isEditing = computed(() => channel.value === 'edit');

/** 编辑态已挂上编辑器帧时禁用浏览的「打开」，避免两套流程同时改状态。 */
const browseDisabled = computed(() => isEditing.value && Boolean(glide.editorUrl.value));

const onAddressInput = (event: Event): void => {
  const target = event.target as HTMLInputElement | null;
  updateAddress(target ? target.value : '');
};

const submit = (): void => {
  openAddress(addressInput.value);
};

/**
 * 切换通道。
 *
 * @param next 目标通道。
 */
const selectChannel = (next: 'browse' | 'edit'): void => {
  if (channel.value === next) {
    return;
  }
  void switchChannel(next);
};

/** 按失败层重试（服务层重启 / 编辑器层重建 / 页面层重新预填）。 */
const retryEdit = (): void => {
  void glide.retry();
};
</script>

<template>
  <div class="project-page-preview">
    <form class="address-bar" @submit.prevent="submit">
      <input
        class="address-input"
        type="text"
        name="project-page-address"
        autocomplete="off"
        spellcheck="false"
        :value="addressInput"
        :aria-label="t('projectPagePreview.addressAria')"
        :placeholder="t('projectPagePreview.addressPlaceholder')"
        :aria-invalid="addressError ? 'true' : 'false'"
        @input="onAddressInput"
      />
      <button type="submit" class="primary" :disabled="browseDisabled" :aria-label="t('projectPagePreview.openAddress')">
        {{ t('projectPagePreview.openAddress') }}
      </button>
      <button
        type="button"
        :disabled="!committedUrl || isEditing"
        :aria-label="t('projectPagePreview.reload')"
        @click="reload"
      >
        {{ t('projectPagePreview.reload') }}
      </button>
      <!-- 通道切换：aria-pressed 双按钮（文件标签已占用 role=tab，语义不能混） -->
      <div class="channel-switch" role="group" :aria-label="t('glideEditor.channelLabel')">
        <button
          type="button"
          class="channel-browse"
          :aria-pressed="!isEditing"
          :title="t('glideEditor.channelBrowse')"
          @click="selectChannel('browse')"
        >
          {{ t('glideEditor.channelBrowse') }}
        </button>
        <button
          type="button"
          class="channel-edit"
          :aria-pressed="isEditing"
          :title="t('glideEditor.channelEdit')"
          @click="selectChannel('edit')"
        >
          {{ t('glideEditor.channelEdit') }}
        </button>
      </div>
    </form>

    <p v-if="addressError" class="address-error" role="alert">{{ addressError }}</p>

    <!-- 浏览态状态行（阶段一语义一个字不改） -->
    <div v-if="!isEditing" class="status-row">
      <span class="status-text" :class="stateClass" role="status">{{ statusText }}</span>
      <span class="browse-mode">{{ t('projectPagePreview.browseMode') }}</span>
    </div>

    <!-- 编辑态状态行：阶段文案 + 设计模式说明 -->
    <div v-else class="status-row edit-status">
      <span class="status-text edit-phase" :class="`edit-${glide.phase.value}`" role="status">{{ glide.phaseText.value }}</span>
      <span v-if="glide.phase.value === 'editing'" class="design-mode">{{ t('glideEditor.designModeNotice') }}</span>
      <span v-if="glide.version.value" class="glide-version">{{ t('glideEditor.versionLabel', {version: glide.version.value}) }}</span>
    </div>

    <p v-if="!isEditing && diagnoseText" class="diagnose-text" role="note">{{ diagnoseText }}</p>

    <!-- 三层失败归属：标题与说明都按层分派，三层互不复用；任何文案都不出现「已写入源码」 -->
    <div v-if="isEditing && glide.failureTitle.value" class="editor-failure" :class="`layer-${glide.failureLayer.value}`" role="alert">
      <p class="failure-title">{{ glide.failureTitle.value }}</p>
      <p class="failure-hint">{{ glide.failureHint.value }}</p>
      <button v-if="glide.canRetry.value" type="button" class="failure-retry" @click="retryEdit">{{ t('glideEditor.retry') }}</button>
      <details v-if="glide.logTail.value.length" class="failure-log">
        <summary>{{ t('glideEditor.logTailTitle') }}</summary>
        <pre>{{ glide.logTail.value.join('\n') }}</pre>
      </details>
    </div>

    <!-- 预填失败：给明确的手工步骤，不抛错、不阻塞 -->
    <p v-if="isEditing && glide.prefillHint.value" class="prefill-hint" role="note">{{ glide.prefillHint.value }}</p>
    <!-- 在途写入未确认：只提示「核对文件」，不给成功字样 -->
    <p v-if="glide.writeUnconfirmedText.value" class="write-unconfirmed" role="alert">{{ glide.writeUnconfirmedText.value }}</p>
    <!-- 已保存：只有上游回执 success && changedFiles 非空时才可能非空 -->
    <p v-if="glide.savedNotice.value" class="saved-notice" role="status">{{ glide.savedNotice.value }}</p>

    <div class="frame-area">
      <!--
        浏览帧与编辑器帧**互斥渲染**：同时存在时两层诊断会互相干扰，失败归属就失去意义。
        两者都以 generation 作 key —— 浏览态用阶段一的代次，编辑态用编辑状态机的代次。
      -->
      <iframe
        v-if="!isEditing && committedUrl"
        :key="`browse-${generation}`"
        class="page-frame"
        :src="committedUrl"
        :title="frameTitle"
        :sandbox="FRAME_SANDBOX"
        referrerpolicy="no-referrer"
        @load="handleFrameLoad"
      ></iframe>
      <iframe
        v-else-if="isEditing && glide.editorUrl.value"
        :key="`editor-${glide.generation.value}`"
        class="editor-frame"
        :src="glide.editorUrl.value"
        :title="editorFrameTitle"
        :sandbox="FRAME_SANDBOX"
        referrerpolicy="no-referrer"
      ></iframe>
      <div v-else-if="isEditing" class="frame-placeholder editor-placeholder">{{ glide.phaseText.value }}</div>
      <div v-else class="frame-placeholder">{{ t('projectPagePreview.emptyHint') }}</div>
    </div>
  </div>
</template>

<style scoped>
.project-page-preview { display: flex; flex-direction: column; height: 100%; min-height: 0; gap: 8px; padding: 12px 16px 14px; }
.address-bar { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.address-input { flex: 1; min-width: 0; padding: 6px 10px; font-size: var(--lx-font-size-md); font-family: inherit; color: inherit; background: var(--file-tab, #f4f4f5); border: 1px solid var(--file-line, #e4e4e7); border-radius: 8px; }
.address-input:focus-visible { outline: 2px solid #6366f1; outline-offset: -2px; }
.address-bar button { flex-shrink: 0; padding: 6px 10px; font-size: var(--lx-font-size-md); color: inherit; cursor: pointer; background: transparent; border: 1px solid var(--file-line, #e4e4e7); border-radius: 8px; }
.address-bar button.primary { color: #fff; background: #6366f1; border-color: #6366f1; }
.address-bar button:hover:not(:disabled) { filter: brightness(.96); }
.address-bar button:disabled { opacity: .45; cursor: default; }
.address-bar button:focus-visible { outline: 2px solid #6366f1; outline-offset: 1px; }
.channel-switch { display: flex; flex-shrink: 0; gap: 2px; padding: 2px; border: 1px solid var(--file-line, #e4e4e7); border-radius: 8px; }
.channel-switch button { padding: 5px 9px; border: 0; border-radius: 6px; }
.channel-switch button[aria-pressed='true'] { background: var(--file-tab, #f4f4f5); font-weight: 600; }
.address-error { margin: 0; font-size: var(--lx-font-size-md); color: #dc2626; }
.status-row { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; font-size: var(--lx-font-size-sm); color: var(--file-muted, #71717a); }
.status-text.state-timeout, .status-text.edit-timeout { color: #b45309; }
.status-text.state-failed, .status-text.edit-failed { color: #dc2626; }
.browse-mode, .design-mode, .glide-version { opacity: .85; }
.diagnose-text { margin: 0; font-size: var(--lx-font-size-sm); color: #b45309; }
.editor-failure { display: flex; flex-direction: column; gap: 4px; padding: 8px 10px; font-size: var(--lx-font-size-sm); border-radius: 8px; background: #ef444410; }
.editor-failure .failure-title { margin: 0; font-weight: 600; color: #dc2626; }
.editor-failure .failure-hint { margin: 0; color: var(--file-muted, #71717a); }
.failure-retry { align-self: flex-start; padding: 4px 10px; font-size: var(--lx-font-size-sm); color: inherit; cursor: pointer; background: transparent; border: 1px solid var(--file-line, #e4e4e7); border-radius: 6px; }
.failure-log pre { max-height: 120px; margin: 4px 0 0; overflow: auto; font-size: var(--lx-font-size-sm); }
.prefill-hint, .write-unconfirmed { margin: 0; font-size: var(--lx-font-size-sm); color: #b45309; }
.saved-notice { margin: 0; font-size: var(--lx-font-size-sm); color: #15803d; }
.frame-area { flex: 1; min-height: 0; overflow: hidden; border: 1px solid var(--file-line, #e4e4e7); border-radius: 10px; background: #fff; }
.page-frame, .editor-frame { display: block; width: 100%; height: 100%; border: 0; background: #fff; }
.frame-placeholder { height: 100%; display: grid; place-items: center; padding: 0 20px; font-size: var(--lx-font-size-md); color: var(--file-muted, #71717a); text-align: center; }
</style>
