package com.summit.lx.speech.infrastructure.engine;

import com.summit.lx.shared.exception.ClientException;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * RIFF/WAVE 格式校验：一次性识别 CLI 只吃 16kHz 单声道 16-bit PCM WAV，
 * 不合格的录音在起子进程之前就给中文终态，不让它跑到模型加载里再失败。
 */
public final class WavPcmValidator {

    /** 本地引擎要求的固定采样率。 */
    public static final int EXPECTED_SAMPLE_RATE = 16_000;
    private static final int PCM_FORMAT_TAG = 1;
    private static final int EXPECTED_CHANNELS = 1;
    private static final int EXPECTED_BITS_PER_SAMPLE = 16;
    private static final int MIN_HEADER_BYTES = 44;

    private WavPcmValidator() {
    }

    /** 校验 WAV 字节数组格式与是否含音频数据。 */
    public static void validate(byte[] wavBytes) {
        if (wavBytes == null || wavBytes.length < MIN_HEADER_BYTES) {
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
        int dataSize = -1;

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
                dataSize = chunkSize;
                break;
            }
            // RIFF 块按 2 字节偶对齐填充。
            pos = bodyOffset + chunkSize + (chunkSize & 1);
        }

        if (!hasFmt || dataSize < 0
                || audioFormat != PCM_FORMAT_TAG
                || channels != EXPECTED_CHANNELS
                || bitsPerSample != EXPECTED_BITS_PER_SAMPLE
                || sampleRate != EXPECTED_SAMPLE_RATE) {
            throw invalidFormat();
        }
        if (dataSize / 2 <= 0) {
            throw new ClientException("录音内容为空，请重新录制");
        }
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
