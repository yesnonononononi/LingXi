/** 模型用途：一个模型只服务一种用途，图片 / 语音能力不能承担对话与旁路调用。 */
export type ModelUse = 'chat' | 'image' | 'audio';

export function modelUseOf(model: {provider?: string | null}): ModelUse {
  if (model.provider === 'default-image-model') return 'image';
  if (model.provider === 'default-audio-model') return 'audio';
  return 'chat';
}

/** 能承担对话、工具调用与旁路用途的文本模型。 */
export function isChatModel(model: {provider?: string | null}): boolean {
  return modelUseOf(model) === 'chat';
}

/** 生图模型：只能被生图工具调用。 */
export function isImageModel(model: {provider?: string | null}): boolean {
  return modelUseOf(model) === 'image';
}

/** 语音模型：只能被朗读与语音输入调用。 */
export function isAudioModel(model: {provider?: string | null}): boolean {
  return modelUseOf(model) === 'audio';
}
