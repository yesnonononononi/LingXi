package com.summit.lx.workflow.infrastructure.tools.file;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 「这堆字节是不是 UTF-8 文本」的判据：二进制嗅探 + 严格解码，读取工具与删除登记共用一处。
 *
 * <p><b>为什么必须共用</b>：两个调用点各写一套，迟早会出现「读取工具拒绝的二进制文件、
 * 删除工具却登记成文本差异」这种同一份改动两端口径打架的情况。判据只有这一份，
 * 两个调用点各自决定拿到结果后做什么。</p>
 */
public final class Utf8Text {

    /** 只看开头这一段判二进制，避免为判定扫全文件。 */
    private static final int SNIFF_BYTES = 8 * 1024;

    private Utf8Text() {
    }

    /** 含 NUL 的按二进制处理：UTF-8 解码器对这种内容要么抛错，要么吐出满屏替换符。 */
    public static boolean isBinary(byte[] bytes) {
        int limit = Math.min(bytes.length, SNIFF_BYTES);
        for (int index = 0; index < limit; index++) {
            if (bytes[index] == 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * 严格解码：非 UTF-8 的字节必须报错，不能被静默替换成满屏问号。
     *
     * @throws CharacterCodingException 字节不是合法的 UTF-8 编码
     */
    public static String decode(byte[] bytes) throws CharacterCodingException {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return decoder.decode(ByteBuffer.wrap(bytes)).toString();
    }
}
