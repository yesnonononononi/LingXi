package com.summit.dp.workflow.infrastructure.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;

import java.nio.file.Path;

/**
 * 文件类策略共用的目标路径解析：从入参取出 {@code path}，再折算成绝对路径。
 *
 * <p>三条相邻策略（记忆写守卫、文件安全规则、越界写入审批）原先各写一份读取与解析，
 * 无工作区时的口径三处分叉。这里收成一份：有工作区按工作区解析；没有工作区只认绝对路径
 * —— 相对路径无从确定指向，交给执行器自己的参数校验报错。</p>
 *
 * <p>用 {@code resolve} 而不是 {@code resolveInside}：被规则保护的多半是工作区外的隐私目录，
 * 越界本身由越界审批管，这里只关心「落在哪条规则的范围里」。</p>
 */
final class FilePathTargets {

    private FilePathTargets() {
    }

    /** 入参里 {@code path} 的值；没给、不是合法 JSON 对象或字段缺失时为 {@code null}。 */
    static String readPath(ObjectMapper objectMapper, String args) {
        if (args == null || args.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(args);
            return node != null && node.hasNonNull(ToolCallKeys.PATH)
                    ? node.get(ToolCallKeys.PATH).asText() : null;
        } catch (Exception unreadable) {
            return null;
        }
    }

    /** {@code path} 折算成的绝对路径；无法解析（无工作区下的相对路径、非法路径）时返回 {@code null}。 */
    static Path resolve(Workspace workspace, String path) {
        try {
            if (workspace != null) {
                return workspace.resolve(path).toAbsolutePath().normalize();
            }
            Path raw = Path.of(path);
            return raw.isAbsolute() ? raw.toAbsolutePath().normalize() : null;
        } catch (RuntimeException unusable) {
            return null;
        }
    }
}
