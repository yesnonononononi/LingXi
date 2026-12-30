<script setup lang="ts">
/**
 * 设置页列表卡片的标识区：头像与「名称 + 描述」垂直列水平并排。
 *
 * 存在的理由：智能体卡与团队卡各自抄了一遍同一套布局 —— 头像尺寸（`w-5 h-5` 挤在名称行里）、
 * 名称与描述的垂直关系、徽标换行容器，改一次要改两处，还容易只改一处。
 *
 * 分区契约：
 * - `#badges`：名称行的附注徽标（内置 / 模型 / 通用 / 管理者…），跟随名称换行；
 * - 默认插槽：描述下方的附加内容（团队规则、成员列表），与名称左对齐、缩进到头像右侧；
 * - 头像三态：图片 URL → Emoji → 未配置头像时的首字符默认头像（首字符取法见 `utils/agentAvatar`）；
 * - 明暗差异交给 `dark:` 变体，不收 `isDark`。
 */
import {computed} from 'vue';
import {isImageAvatar} from '../../utils/avatar';
import {agentAvatarLetter} from '../../utils/agentAvatar';

const props = withDefaults(defineProps<{
  /** 头像：图片 URL 走 `<img>`，其余按 Emoji 文本渲染，空则回落到首字符默认头像 */
  avatar?: string;
  name: string;
  /** 已解析好的描述文本（空值兜底由调用方决定，如「暂无描述」） */
  description: string;
}>(), {avatar: ''});

/** 默认头像字符：与团队成员列表同一口径（空名退化成 `?`） */
const initial = computed(() => agentAvatarLetter(props.name));
</script>

<template>
  <div class="flex items-start gap-3 min-w-0 flex-1">
    <img
      v-if="isImageAvatar(avatar)"
      :src="avatar"
      :alt="name"
      class="w-10 h-10 rounded-full object-cover shrink-0"
    />
    <span
      v-else-if="avatar"
      class="w-10 h-10 rounded-full flex items-center justify-center text-xl leading-none shrink-0 select-none bg-lx-surface-active/80 dark:bg-lx-surface-hover"
    >{{ avatar }}</span>
    <span
      v-else
      class="w-10 h-10 rounded-full shrink-0 flex items-center justify-center text-base font-medium leading-none select-none bg-lx-surface-sunken text-lx-secondary border border-lx-border-faint"
    >{{ initial }}</span>
    <div class="space-y-1.5 min-w-0 flex-1">
      <div class="flex items-center gap-2 flex-wrap">
        <span class="text-sm font-semibold truncate text-lx-primary">
          {{ name }}
        </span>
        <slot name="badges" />
      </div>
      <p class="text-xs line-clamp-2 text-lx-muted">
        {{ description }}
      </p>
      <slot />
    </div>
  </div>
</template>
