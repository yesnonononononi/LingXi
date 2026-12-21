/**
 * 将浏览器 MediaRecorder 产出的音频 Blob 解码、混音为单声道并重采样到 16kHz 16-bit PCM WAV。
 *
 * <p>本地离线识别引擎直接消费 16kHz 单声道 16-bit PCM WAV，前端在此完成转码可保持服务端零 ffmpeg 依赖。</p>
 */

const TARGET_SAMPLE_RATE = 16_000;
const WAV_HEADER_BYTES = 44;

type WebkitWindow = Window & {
  AudioContext?: typeof AudioContext;
  webkitAudioContext?: typeof AudioContext;
  OfflineAudioContext?: typeof OfflineAudioContext;
  webkitOfflineAudioContext?: typeof OfflineAudioContext;
};

function resolveAudioContextCtor(): typeof AudioContext {
  const win = window as WebkitWindow;
  const Ctor = win.AudioContext ?? win.webkitAudioContext;
  if (!Ctor) {
    throw new Error('当前环境不支持 AudioContext');
  }
  return Ctor;
}

function resolveOfflineAudioContextCtor(): typeof OfflineAudioContext {
  const win = window as WebkitWindow;
  const Ctor = win.OfflineAudioContext ?? win.webkitOfflineAudioContext;
  if (!Ctor) {
    throw new Error('当前环境不支持 OfflineAudioContext');
  }
  return Ctor;
}

function writeAscii(view: DataView, offset: number, text: string): void {
  for (let i = 0; i < text.length; i += 1) {
    view.setUint8(offset + i, text.charCodeAt(i));
  }
}

function encodeMonoPcm16Wav(samples: Float32Array, sampleRate: number): ArrayBuffer {
  const dataBytes = samples.length * 2;
  const buffer = new ArrayBuffer(WAV_HEADER_BYTES + dataBytes);
  const view = new DataView(buffer);

  writeAscii(view, 0, 'RIFF');
  view.setUint32(4, 36 + dataBytes, true);
  writeAscii(view, 8, 'WAVE');
  writeAscii(view, 12, 'fmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true);
  view.setUint16(22, 1, true);
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, sampleRate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  writeAscii(view, 36, 'data');
  view.setUint32(40, dataBytes, true);

  let offset = WAV_HEADER_BYTES;
  for (let i = 0; i < samples.length; i += 1) {
    const clamped = Math.max(-1, Math.min(1, samples[i] ?? 0));
    const int16 = clamped < 0 ? clamped * 0x8000 : clamped * 0x7fff;
    view.setInt16(offset, Math.round(int16), true);
    offset += 2;
  }
  return buffer;
}

/** 将录音 Blob 编码为 16kHz 单声道 16-bit PCM WAV Blob。 */
export async function encodeBlobToWav16kMono(blob: Blob): Promise<Blob> {
  const AudioContextCtor = resolveAudioContextCtor();
  const OfflineAudioContextCtor = resolveOfflineAudioContextCtor();
  const sourceBytes = await blob.arrayBuffer();
  const decodeContext = new AudioContextCtor();
  let decoded: AudioBuffer;
  try {
    decoded = await decodeContext.decodeAudioData(sourceBytes.slice(0));
  } finally {
    void decodeContext.close().catch(() => {});
  }

  const targetLength = Math.max(1, Math.ceil(decoded.duration * TARGET_SAMPLE_RATE));
  const offline = new OfflineAudioContextCtor(1, targetLength, TARGET_SAMPLE_RATE);
  const source = offline.createBufferSource();
  source.buffer = decoded;
  source.connect(offline.destination);
  source.start(0);

  const rendered = await offline.startRendering();
  const wavBuffer = encodeMonoPcm16Wav(rendered.getChannelData(0), TARGET_SAMPLE_RATE);
  return new Blob([wavBuffer], {type: 'audio/wav'});
}
