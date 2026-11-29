package com.summit.dp.workflow.application.linereview;

import com.summit.dp.shared.exception.ClientException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 把「工作目录 + 路径」解析成真实文件，并读出它的文本行。
 *
 * <p>路径口径与 Electron 侧预览器同源（{@code frontend/electron/file-preview.cjs} 的
 * {@code resolvePreviewFile}）：绝对路径整机只读放行，相对路径锚定会话工作目录，
 * 解析后再比对一次真实路径 —— 少了最后一次比对，一个指向工作区外的符号链接就能把
 * 整机任意文件塞进模型上下文。</p>
 *
 * <p>编码回落顺序也与预览器一致（UTF-8 → GB18030）：预览能打开的文件，行评论也读得了，
 * 否则会出现「看得见却送不出去」。</p>
 */
@Component
public class SourceLineReader {

    /**
     * 单文件读取上限。
     *
     * <p>预览器只显示前 3000 行，这里不设上限的话，用户对着一个几百 MB 的日志点一行评论，
     * 服务端就得把它整个读进内存再切行。</p>
     */
    private static final long MAX_FILE_BYTES = 5L * 1024 * 1024;

    /** 绝对路径整机放行，相对路径锚定会话工作目录；两者都要求最终落到一个真实文件上。 */
    public Path resolve(String workDir, String rawPath) {
        if (rawPath == null || rawPath.isBlank() || rawPath.indexOf('\0') >= 0) {
            throw new ClientException("文件路径不合法");
        }
        Path candidate = Path.of(rawPath);
        if (candidate.isAbsolute()) {
            return requireFile(realPath(candidate));
        }
        if (workDir == null || workDir.isBlank()) {
            throw new ClientException("当前会话没有工作目录，无法定位相对路径");
        }
        Path root = realPath(Path.of(workDir));
        // 先按字面判一次越界：`../x` 这类不必去盘上走一趟，报错也能说清是哪一类问题。
        Path resolved = root.resolve(rawPath).normalize();
        if (!resolved.startsWith(root)) {
            throw new ClientException("只能评审当前会话工作目录内的文件");
        }
        // 再按真实路径判一次：符号链接 / 目录联接可以把工作区内的路径指到外面去。
        Path real = realPath(resolved);
        if (!real.startsWith(root)) {
            throw new ClientException("文件实际位置不在当前会话工作目录内");
        }
        return requireFile(real);
    }

    /** 读全文并按行切分；行号即下标 + 1，末尾换行不额外算一行。 */
    public List<String> readLines(Path file) {
        try {
            long size = Files.size(file);
            if (size > MAX_FILE_BYTES) {
                throw new ClientException("文件过大，暂不支持行评论（上限 5 MB）");
            }
            return splitLines(decode(Files.readAllBytes(file)));
        } catch (IOException failure) {
            throw new ClientException("文件读取失败: " + failure.getMessage());
        }
    }

    private static Path realPath(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException missing) {
            throw new ClientException("文件不存在或无法访问: " + path);
        }
    }

    private static Path requireFile(Path real) {
        if (!Files.isRegularFile(real)) {
            throw new ClientException("所选路径不是文件");
        }
        return real;
    }

    private static String decode(byte[] bytes) {
        String text = strictDecode(bytes, Charset.forName("UTF-8"));
        if (text == null) {
            text = strictDecode(bytes, Charset.forName("GB18030"));
        }
        if (text == null) {
            throw new ClientException("文件编码无法识别，暂不支持行评论");
        }
        // 与预览器同一条判据：文本里出现除 \n \r \t 之外的控制字符，就是二进制。
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            if (current < 0x20 && current != '\n' && current != '\r' && current != '\t') {
                throw new ClientException("该文件不是文本文件，暂不支持行评论");
            }
        }
        return text;
    }

    /** 严格解码：遇到非法字节就放弃，交给下一种编码，不做替换字符的猜测。 */
    private static String strictDecode(byte[] bytes, Charset charset) {
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException invalid) {
            return null;
        }
    }

    private static List<String> splitLines(String text) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        if (normalized.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>(Arrays.asList(normalized.split("\n", -1)));
        if (lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        return lines;
    }
}
