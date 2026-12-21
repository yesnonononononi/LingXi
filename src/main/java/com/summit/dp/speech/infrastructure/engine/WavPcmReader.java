package com.summit.dp.speech.infrastructure.engine;

import com.summit.dp.shared.exception.ClientException;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 标准 RIFF/WAVE 解析器：校验 16kHz 单声道 16-bit PCM 并归一化为 float32 小端字节数组。
 */
public final class WavPcmReader {

    /** 本地引擎要求的固定采样率。 */
    public static final int EXPECTED_SAMPLE_RATE = 16_000;
    private static final int PCM_FORMAT_TAG = 1;
    private static final int EXPECTED_CHANNELS = 1;
    private static final int EXPECTED_BITS_PER_SAMPLE = 16;

    private WavPcmReader() {
    }

    /** 解码后的 PCM 载荷。 */
    public record PcmFloat32(int sampleRate, byte[] littleEndianFloatBytes) {
    }

    /** 解析并校验 WAV 字节数组。 */
    public static PcmFloat32 read(byte[] wavBytes) {
        if (wavBytes == null || wavBytes.length < 44) {
            throw invalidFormat();
        }
        ByteBuffer buffer = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN);
        if (!matchesTag(wavBytes, 0, "RIFF") || !matchesTag(wavBytes, 8, "WAVE")) {
            throw invalidFormat();
        }
        boolean hasFmt = false;
        int audioFormat = 0;
        int channels = 0;
        int sampleRate = 0;
        int bitsPerSample = 0;
        int dataOffset = -1;
        int dataSize = 0;

        int pos = 12;
        while (pos + 8 <= wavBytes.length) {
            int chunkSize = buffer.getInt(pos + 4);
            int bodyOffset = pos + 8;
            if (chunkSize < 0 || bodyOffset + chunkSize > wavBytes.length) {
                throw invalidFormat();
            }
            if (matchesTag(wavBytes, pos, "fmt ") && chunkSize >= 16) {
                audioFormat = Short.toUnsignedInt(buffer.getShort(bodyOffset));
                channels = Short.toUnsignedInt(buffer.getShort(bodyOffset + 2));
                sampleRate = buffer.getInt(bodyOffset + 4);
                bitsPerSample = Short.toUnsignedInt(buffer.getShort(bodyOffset + 14));
                hasFmt = true;
            } else if (matchesTag(wavBytes, pos, "data")) {
                dataOffset = bodyOffset;
                dataSize = chunkSize;
                break;
            }
            // RIFF 块按 2 字节偶对齐填充。
            pos = bodyOffset + chunkSize + (chunkSize & 1);
        }

        if (!hasFmt || dataOffset < 0
                || audioFormat != PCM_FORMAT_TAG
                || channels != EXPECTED_CHANNELS
                || bitsPerSample != EXPECTED_BITS_PER_SAMPLE
                || sampleRate != EXPECTED_SAMPLE_RATE) {
            throw invalidFormat();
        }
        int sampleCount = dataSize / 2;
        if (sampleCount <= 0) {
            throw new ClientException("录音内容为空，请重新录制");
        }
        byte[] floatBytes = new byte[sampleCount * 4];
        ByteBuffer out = ByteBuffer.wrap(floatBytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < sampleCount; i++) {
            short sample = buffer.getShort(dataOffset + i * 2);
            out.putFloat(sample / 32768.0f);
        }
        return new PcmFloat32(sampleRate, floatBytes);
    }

    private static boolean matchesTag(byte[] bytes, int offset, String tag) {
        return bytes[offset] == (byte) tag.charAt(0)
                && bytes[offset + 1] == (byte) tag.charAt(1)
                && bytes[offset + 2] == (byte) tag.charAt(2)
                && bytes[offset + 3] == (byte) tag.charAt(3);
    }

    private static ClientException invalidFormat() {
        return new ClientException("本地语音识别需要 16kHz 单声道 16-bit PCM WAV 音频");
    }
}
