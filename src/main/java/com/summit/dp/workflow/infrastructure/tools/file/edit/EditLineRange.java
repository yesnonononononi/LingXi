package com.summit.dp.workflow.infrastructure.tools.file.edit;

/**
 * 一处编辑在文件中的行号区间：行号从 1 起，{@code 0} 表示该侧不存在。
 *
 * <p>旧侧按编辑前文件计，新侧按编辑后文件计；多处编辑时每处各一份，前端据此逐块标行号。</p>
 */
public record EditLineRange(int oldStartLine, int oldEndLine, int newStartLine, int newEndLine) {
}
