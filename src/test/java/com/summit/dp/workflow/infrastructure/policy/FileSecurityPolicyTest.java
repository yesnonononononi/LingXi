package com.summit.dp.workflow.infrastructure.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.sandbox_security.application.FileRuleMatcher;
import com.summit.dp.sandbox_security.application.FileRuleMatcher.Operation;
import com.summit.dp.sandbox_security.domain.model.SecurityAction;
import com.summit.dp.sandbox_security.domain.model.SecurityDecision;
import com.summit.dp.toolcall.domain.model.ToolCallKeys;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.delete.DeleteFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.edit.EditFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.read.ReadDocumentToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.read.ReadFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.search.SearchFilesToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.write.WriteFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.image.GenerateImageToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.image.ReadImageToolExecutor;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FileSecurityPolicyTest {

    /** 工具实现所在包：守卫从这里反推，不维护手写清单。 */
    private static final String TOOL_PACKAGE = "com.summit.dp.workflow.infrastructure.tools";

    private final ObjectMapper mapper = new ObjectMapper();
    private final FileRuleMatcher matcher = mock(FileRuleMatcher.class);
    private final FileSecurityPolicy policy = new FileSecurityPolicy(mapper, matcher);
    private final Path protectedDir = Path.of(System.getProperty("user.home"), ".ssh").toAbsolutePath().normalize();

    /**
     * 造一个调用：执行器走真实方法实现（只问它自述的操作，不跑 execute），
     * 因此断言的是生产判据本身，而不是 mock 的返回值。
     */
    private ToolExecution call(Class<? extends ToolExecutor> executorType, String toolName, String path)
            throws Exception {
        return call(Mockito.mock(executorType, Mockito.CALLS_REAL_METHODS), toolName, path);
    }

    private ToolExecution call(ToolExecutor executor, String toolName, String path) throws Exception {
        Workspace workspace = mock(Workspace.class);
        when(workspace.resolve(anyString())).thenAnswer(invocation -> Path.of(invocation.getArgument(0, String.class)));
        return ToolExecution.builder()
                .workspace(workspace)
                .args(mapper.writeValueAsString(Map.of("path", path)))
                .toolDefinition(ToolDefinition.builder().name(toolName).id(toolName)
                        .executor(executor)
                        .maxOutput(100).timeout(5L).build())
                .build();
    }

    private void denyEverything() {
        when(matcher.evaluate(any(), any(), any()))
                .thenReturn(new SecurityDecision(SecurityAction.DENY, protectedDir.toString(), "PATH", null));
    }

    @Test
    void deniedPathStopsTheCallWithAnExplanationNamingThePath() throws Exception {
        denyEverything();
        ToolExecuteResult result = policy.onBeforeToolExecution(
                call(ReadFileToolExecutor.class, ToolCatalog.READ_FILE, protectedDir.resolve("id_rsa").toString()));
        assertNotNull(result, "命中拒绝规则时必须返回拒绝结果，而不是放行");
        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("文件访问被安全规则禁止"), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("id_rsa"), result.getToolOutput());
    }

    @Test
    void everyPathToolIsMappedToItsOwnOperation() throws Exception {
        when(matcher.evaluate(any(), any(), any())).thenReturn(null);
        String target = protectedDir.resolve("key").toString();

        policy.onBeforeToolExecution(call(ReadFileToolExecutor.class, ToolCatalog.READ_FILE, target));
        policy.onBeforeToolExecution(call(ReadDocumentToolExecutor.class, ToolCatalog.READ_DOCUMENT, target));
        policy.onBeforeToolExecution(call(SearchFilesToolExecutor.class, ToolCatalog.SEARCH_FILES, target));
        policy.onBeforeToolExecution(call(ReadImageToolExecutor.class, ToolCatalog.READ_IMAGE, target));
        policy.onBeforeToolExecution(call(WriteFileToolExecutor.class, ToolCatalog.WRITE_FILE, target));
        policy.onBeforeToolExecution(call(EditFileToolExecutor.class, ToolCatalog.EDIT_FILE, target));
        policy.onBeforeToolExecution(call(GenerateImageToolExecutor.class, ToolCatalog.GENERATE_IMAGE, target));
        policy.onBeforeToolExecution(call(DeleteFileToolExecutor.class, ToolCatalog.DELETE_FILE, target));

        Path resolved = Path.of(target).toAbsolutePath().normalize();
        verify(matcher, times(4)).evaluate(eq(resolved), eq(Operation.READ), any());
        verify(matcher, times(3)).evaluate(eq(resolved), eq(Operation.WRITE), any());
        verify(matcher, times(1)).evaluate(eq(resolved), eq(Operation.DELETE), any());
        verifyNoMoreInteractions(matcher);
    }

    @Test
    void nonFileToolsAndMissingArgumentsAreNotJudged() throws Exception {
        denyEverything();
        ToolExecutor command = mock(ToolExecutor.class);
        ToolExecutor checklist = mock(ToolExecutor.class);
        assertNull(policy.onBeforeToolExecution(call(command, ToolCatalog.EXECUTE_COMMAND, protectedDir.toString())));
        assertNull(policy.onBeforeToolExecution(call(checklist, ToolCatalog.CREATE_CHECKLIST, protectedDir.toString())));
        verifyNoInteractions(matcher);
    }

    @Test
    void unparsableArgumentsFallThroughToTheExecutor() throws Exception {
        ToolExecution broken = ToolExecution.builder()
                .workspace(mock(Workspace.class))
                .args("{\"path\": ")
                .toolDefinition(ToolDefinition.builder().name(ToolCatalog.READ_FILE).id(ToolCatalog.READ_FILE)
                        .executor(mock(ReadFileToolExecutor.class)).maxOutput(100).timeout(5L).build())
                .build();
        assertNull(policy.onBeforeToolExecution(broken));
        verifyNoInteractions(matcher);
    }

    @Test
    void runsBeforeTheOutOfWorkspaceApprovalCard() {
        // 先裁决再弹卡：被规则禁止的路径不该先给用户一张「点批准就能写」的卡。
        assertTrue(policy.order() < new FileWriteApprovalPolicy(null, null, null).order(),
                "文件规则必须早于越界写入审批");
    }

    @Test
    void absolutePathIsStillJudgedWithoutAWorkspace() throws Exception {
        denyEverything();
        ToolExecution noWorkspace = ToolExecution.builder()
                .args(mapper.writeValueAsString(Map.of("path", protectedDir.resolve("id_rsa").toString())))
                .toolDefinition(ToolDefinition.builder().name(ToolCatalog.READ_FILE).id(ToolCatalog.READ_FILE)
                        .executor(Mockito.mock(ReadFileToolExecutor.class, Mockito.CALLS_REAL_METHODS))
                        .maxOutput(100).timeout(5L).build())
                .build();
        ToolExecuteResult result = policy.onBeforeToolExecution(noWorkspace);
        assertNotNull(result, "没有工作区时绝对路径仍必须受规则约束");
        assertFalse(result.isSuccess());
    }

    /**
     * 守卫：带 {@code path} 参数的工具必须自述文件操作。
     *
     * <p>这条替代了过去那份手写「工具名 → 操作」清单。漏登记的代价是静默绕开用户画下的隐私边界
     * （{@code read_document} 就曾如此），所以判据改成<b>从 {@code @Tool} 声明反推</b>：
     * 带 path 参数就必须实现 {@link PathFileToolExecutor}，不依赖任何手工清单。</p>
     */
    @Test
    void everyToolWithAPathParameterDeclaresItsOperation() {
        List<Class<?>> pathTools = toolsDeclaringPathParameter();
        assertFalse(pathTools.isEmpty(),
                "扫描不到任何带 path 参数的工具，说明扫描范围写错了，这条守卫会假绿");
        for (Class<?> type : pathTools) {
            assertTrue(PathFileToolExecutor.class.isAssignableFrom(type),
                    type.getSimpleName() + " 能读写既有文件，必须实现 PathFileToolExecutor，"
                            + "否则会绕过文件安全规则里用户画下的拒绝清单");
            PathFileToolExecutor executor = (PathFileToolExecutor) Mockito.mock(type, Mockito.CALLS_REAL_METHODS);
            assertNotNull(executor.fileOperation(), type.getSimpleName() + " 必须自述文件操作");
        }
    }

    /** 扫描工具包，取出所有声明了 {@code path} 参数的 {@code @Tool} 执行器。 */
    private static List<Class<?>> toolsDeclaringPathParameter() {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Tool.class));
        List<Class<?>> found = new ArrayList<>();
        for (BeanDefinition candidate : scanner.findCandidateComponents(TOOL_PACKAGE)) {
            Class<?> type;
            try {
                type = Class.forName(candidate.getBeanClassName());
            } catch (ClassNotFoundException missing) {
                throw new IllegalStateException("工具类无法加载: " + candidate.getBeanClassName(), missing);
            }
            Tool declaration = type.getAnnotation(Tool.class);
            if (declaration == null || !ToolExecutor.class.isAssignableFrom(type)) {
                continue;
            }
            for (ToolProperty property : declaration.parameters().properties()) {
                if (ToolCallKeys.PATH.equals(property.key())) {
                    found.add(type);
                    break;
                }
            }
        }
        return found;
    }
}
