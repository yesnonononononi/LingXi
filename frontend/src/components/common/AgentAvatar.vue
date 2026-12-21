<script setup lang="ts">
/**
 * 子代理头像：子会话不带头像字段，按名字生成首字符 + 稳定底色头像（见 utils/agentAvatar）。
 *
 * <p>底色与白字走内联样式而非主题令牌：头像色是名字身份，不随换肤变化。</p>
 */
import {computed} from 'vue';
import {agentAvatarColor, agentAvatarLetter} from '../../utils/agentAvatar';

const props = withDefaults(defineProps<{
  /** 子代理名称，首字符与底色都由它派生 */
  name: string;
  /** 头像边长（像素） */
  size?: number;
}>(), { size: 28 });

const letter = computed(() => agentAvatarLetter(props.name));
const boxStyle = computed(() => ({
  width: `${props.size}px`,
  height: `${props.size}px`,
  backgroundColor: agentAvatarColor(props.name),
  color: '#ffffff',
  fontSize: `${Math.round(props.size * 0.46)}px`,
}));
</script>

<template>
  <span
    aria-hidden="true"
    :style="boxStyle"
    class="inline-flex shrink-0 select-none items-center justify-center rounded-full font-semibold leading-none"
  >{{ letter }}</span>
</template>
