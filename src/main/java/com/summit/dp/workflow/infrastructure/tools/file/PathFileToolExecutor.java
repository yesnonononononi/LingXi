package com.summit.dp.workflow.infrastructure.tools.file;

import com.summit.core.tool.ToolExecutor;
import com.summit.dp.sandbox_security.application.FileRuleMatcher;

/**
 * 路径型文件工具的自述：本工具对 {@code path} 参数指向的文件做了什么。
 *
 * <p><b>判据必须随执行器走</b>，不能在策略层再维护一份「工具名 → 读写删」的表：两份清单必然漂移，
 * 漏登记的新工具不会报错，只会静默绕过文件安全规则（{@code read_document} 就是这样漏掉的）。
 * 执行器实例由 {@code ToolDefinition#executor()} 直接可得，策略层问它一句即可。</p>
 *
 * <p>目标路径的参数名在这些工具里统一是 {@code path}，因此不额外声明参数名方法。
 * 新增任何读写删既有文件的工具，都必须实现本接口。</p>
 */
public interface PathFileToolExecutor extends ToolExecutor {

    /** 本工具对 {@code path} 指向的文件做了什么：规则按读、写、删三列分别判定。 */
    FileRuleMatcher.Operation fileOperation();
}
