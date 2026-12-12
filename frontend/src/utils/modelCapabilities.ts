/**
 * 接口用途：模型行的身份是「提供商 + 模型名 + 用途」，同一个模型名的对话、生图、朗读、转写是四条独立记录，
 * 因为它们的请求地址不同。与后端 ModelCapability 枚举同名。
 */
export type ModelCapability = 'CHAT' | 'IMAGE' | 'AUDIO_SPEECH' | 'AUDIO_TRANSCRIPTION';

/** 模型行身份：同一提供商下「模型名 + 用途」唯一，与后端判重键一致。 */
export function modelIdentity(modelName: string, capability: ModelCapability): string {
  return `${modelName}\u0000${capability}`;
}

/** 旧数据只有框架 provider 名，按它回填用途。 */
export function modelCapabilityOf(model: {
  capability?: ModelCapability | null;
  provider?: string | null;
}): ModelCapability {
  if (model.capability) return model.capability;
  if (model.provider === 'default-image-model') return 'IMAGE';
  if (model.provider === 'default-audio-model') return 'AUDIO_SPEECH';
  return 'CHAT';
}

/** 能承担对话、工具调用与旁路用途的文本模型。 */
export function isChatModel(model: {capability?: ModelCapability | null; provider?: string | null}): boolean {
  return modelCapabilityOf(model) === 'CHAT';
}

/** 生图模型：只能被生图工具调用。 */
export function isImageModel(model: {capability?: ModelCapability | null; provider?: string | null}): boolean {
  return modelCapabilityOf(model) === 'IMAGE';
}

/** 语音合成模型：只服务朗读。 */
export function isSpeechModel(model: {capability?: ModelCapability | null; provider?: string | null}): boolean {
  return modelCapabilityOf(model) === 'AUDIO_SPEECH';
}

/** 语音转写模型：只服务语音输入。 */
export function isTranscriptionModel(model: {capability?: ModelCapability | null; provider?: string | null}): boolean {
  return modelCapabilityOf(model) === 'AUDIO_TRANSCRIPTION';
}

/** 语音模型：朗读与语音输入，两路各自独立选择。 */
export function isAudioModel(model: {capability?: ModelCapability | null; provider?: string | null}): boolean {
  const capability = modelCapabilityOf(model);
  return capability === 'AUDIO_SPEECH' || capability === 'AUDIO_TRANSCRIPTION';
}
