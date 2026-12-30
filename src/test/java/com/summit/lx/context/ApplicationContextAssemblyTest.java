package com.summit.lx.context;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.conversation.event.ContextEventPublisher;
import com.summit.core.conversation.event.ContextListener;
import com.summit.core.conversation.event.ContextUpdateEvent;
import com.summit.core.mcp.ScopeMcpProvider;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.runtime.loop.LoopInterceptorProcessor;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecutor;
import com.summit.core.tool.ToolRegistry;
import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.email.application.service.EmailService;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.lifecycle.ExecutionResumeCoordinator;
import com.summit.lx.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.lx.workflow.infrastructure.listener.session.TurnViewRuntimeListener;
import com.summit.lx.workflow.infrastructure.mcp.HostMcpScopeProvider;
import com.summit.lx.workflow.infrastructure.tools.checklist.ChecklistContextInterceptor;
import com.summit.lx.workflow.infrastructure.tools.config.ToolDefinitionSchemaGate;
import com.summit.lx.workflow.infrastructure.tools.memory.MemoryWikiLoader;
import com.summit.lx.workflow.infrastructure.tools.memory.MemoryWikiManager;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentWaitInterceptor;
import com.summit.harness.net.mcp.McpSessionFactory;
import com.summit.harness.springbootautoconfigure.config.mcp.McpAutoConfiguration;
import com.summit.runtime.compact.DefaultContextPruner;
import com.summit.runtime.loop.ContextUsageReporter;
import com.summit.runtime.loop.LoopInterceptorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mockingDetails;

/**
 * 独立验证：真跑一次完整 {@code ApplicationContext} 装配，证明「编译过 → 容器能装」。
 *
 * <p>隔离措施（避免干扰已在 8088 运行的实例与外部依赖）：</p>
 * <ul>
 *   <li>{@code webEnvironment=NONE}：不绑定端口，绝不与运行中的实例抢 8088。</li>
 *   <li>数据源改系统临时目录里的 SQLite 文件库：不去打开实例正在使用的 {@code ~/.lingxi/data/lingxi.sqlite}。</li>
 *   <li>建表交给生产初始化器（ApplicationRunner）跑一遍，顺带验证真实建库脚本能装进容器。</li>
 *   <li>{@code lingxi.data.dir} / 四个 config 路径指向 {@code .run/tmp}，不写用户真实配置。</li>
 *   <li>MCP 使用真实工厂及独立的空配置，验证装配时不连接外部服务。</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "lingxi.data.dir=D:/Code/LingXi/.run/tmp/ctx-verify/data",
        "lingxi.skill.dir=",
        "lingxi.config.sandbox-security.directory=.run/tmp/ctx-verify/security",
        "lingxi.config.settings.path=D:/Code/LingXi/.run/tmp/ctx-verify/settings.json",
        "lingxi.config.mcp.path=D:/Code/LingXi/.run/tmp/ctx-verify/mcp.json",
        "lingxi.config.model.path=D:/Code/LingXi/.run/tmp/ctx-verify/models.json",
        "lingxi.config.personalization.path=D:/Code/LingXi/.run/tmp/ctx-verify/personalization.json",
        "DEEPSEEK_APIKEY=ctx-verify-placeholder"
})
class ApplicationContextAssemblyTest {

    /** 库建在系统临时目录：不打开实例正在用的库，也不在工作区留文件。 */
    private static final String DATABASE_URL = H2TestDatabase.newDatasourceUrl("ctx-verify");

    @org.springframework.test.context.DynamicPropertySource
    static void datasource(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DATABASE_URL);
        registry.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
    }

    @Autowired
    private McpSessionFactory clientFactory;

    @Autowired
    private ApplicationContext context;

    @Test
    void memoryReaderUsesTheManagedExecutorAndIndependentPrototypeIndexes() {
        ToolDefinition<?> definition = context.getBean(ToolRegistry.class).getTool(ToolCatalog.LOAD_MEMORY);
        assertNotNull(definition);
        assertSame(context.getBean(MemoryWikiLoader.class), definition.executor());
        assertTrue(context.getBean(ToolCatalog.class).readOnlyNames().contains(ToolCatalog.LOAD_MEMORY));
        assertNotSame(context.getBean(MemoryWikiManager.class), context.getBean(MemoryWikiManager.class));
    }

    @Test
    void realMcpInfrastructureLoadsWithoutTheFrameworkGlobalSwitch() {
        assertNotNull(context.getBean(McpAutoConfiguration.class));
        assertEquals(1, context.getBeansOfType(McpSessionFactory.class).size());
        assertFalse(mockingDetails(clientFactory).isMock());
        assertEquals(1, context.getBeansOfType(ScopeMcpProvider.class).size());
        assertTrue(context.getBean(ScopeMcpProvider.class) instanceof HostMcpScopeProvider);
        assertTrue(context.getEnvironment().getProperty("lingxi.mcp.enabled") == null);
    }

    @Test
    void allConfigurationRepositoriesUseJsonStorage() {
        assertEquals(Set.of("modelConfigRepositoryImpl", "providerConfigRepositoryImpl",
                "personalizationRepositoryImpl", "mcpRepositoryImpl", "userConfigRepositoryImpl",
                "agentRepositoryImpl", "workspaceRepositoryImpl", "teamRepositoryImpl",
                "securityFilesRepository", "securityTerminalRepository", "securityNetRepository",
                "jsonAcpPeerRepository"),
                context.getBeansOfType(AbstractJsonRepository.class).keySet());
        assertTrue(context.getBean("securityFilesRepository") instanceof AbstractJsonRepository);
        assertTrue(context.getBean("securityTerminalRepository") instanceof AbstractJsonRepository);
        assertTrue(context.getBean("securityNetRepository") instanceof AbstractJsonRepository);
    }

    @Test
    @DisplayName("① SendMailToAgentTool 能装配：新增依赖 ExecutionResumeCoordinator 可解析")
    void sendMailToolAndItsNewDependencyAreWired() {
        assertNotNull(context.getBean(SendMailToAgentTool.class),
                "SendMailToAgentTool 必须是可装配的 bean");
        assertNotNull(context.getBean(ExecutionResumeCoordinator.class),
                "新依赖 ExecutionResumeCoordinator 必须可解析（否则 SendMailToAgentTool 装配失败）");
        assertNotNull(context.getBean(EmailService.class));
    }

    @Test
    @DisplayName("② SubAgentWaitInterceptor 在 List<LoopInterceptor> 中，且被处理器实际收集")
    void waitInterceptorIsCollectedIntoLoopInterceptorList() {
        assertNotNull(context.getBean(SubAgentWaitInterceptor.class));

        Map<String, LoopInterceptor> interceptors = context.getBeansOfType(LoopInterceptor.class);
        assertTrue(interceptors.containsKey("subAgentWaitInterceptor"),
                "SubAgentWaitInterceptor 必须出现在 LoopInterceptor 集合里，实际=" + interceptors.keySet());
        assertTrue(interceptors.containsKey("emailLoopInterceptor"),
                "取信拦截器应同时在列（对照），实际=" + interceptors.keySet());

        // 确认处理器与启动扫描共用工厂，注解注册才会进入实际执行链。
        LoopInterceptorProcessor processor = context.getBean(LoopInterceptorProcessor.class);
        LoopInterceptorFactory factory = context.getBean(LoopInterceptorFactory.class);
        assertSame(factory, ReflectionTestUtils.getField(processor, "loopInterceptorFactory"));
        List<LoopInterceptor> collected = factory.getInterceptors();
        assertTrue(collected.stream().anyMatch(i -> i instanceof SubAgentWaitInterceptor),
                "SubAgentWaitInterceptor 必须被 DefaultLoopInterceptorProcessor 收集，实际=" + collected);
    }

    @Test
    @DisplayName("③ 收尾提醒已从执行链接摘除，清单上下文注入由独立拦截器承接")
    void completionRemindersAreDetachedWhileContextInjectionStaysCollected() {
        Map<String, LoopInterceptor> interceptors = context.getBeansOfType(LoopInterceptor.class);

        assertFalse(interceptors.containsKey("checklistReminderInterceptor"),
                "清单收尾提醒必须不在链上，实际=" + interceptors.keySet());
        assertFalse(interceptors.containsKey("wikiUpdateReminderInterceptor"),
                "wiki 收尾提醒必须不在链上，实际=" + interceptors.keySet());
        // 注入职责已移交：它必须在链上，否则清单进度将彻底不再进入模型上下文。
        assertTrue(interceptors.containsKey("checklistContextInterceptor"),
                "清单上下文注入拦截器必须在链上，实际=" + interceptors.keySet());

        List<LoopInterceptor> collected = context.getBean(LoopInterceptorFactory.class).getInterceptors();
        assertTrue(collected.stream().anyMatch(i -> i instanceof ChecklistContextInterceptor),
                "注入拦截器必须被处理器真实收集，实际=" + collected);
    }

    @Test
    @DisplayName("④ 全量工具 Schema 门禁：装配出来的每个 ToolDefinition 都能被 Jackson 解析并转换成框架工具")
    void everyAssembledToolDefinitionHasUsableSchema() {
        // 门禁 bean 必须真实存在：否则这条断言只剩「我自己也解析了一遍」，挡不住启动期漏检。
        assertEquals(1, context.getBeansOfType(ToolDefinitionSchemaGate.class).size(),
                "启动期 Schema 门禁必须装配且唯一");

        Map<String, ToolDefinition<? extends ToolExecutor>> definitions = context.getBean(ToolRegistry.class).getTools();
        assertTrue(definitions.size() >= 10, "静态装配的工具数量异常，实际=" + definitions.keySet());

        ObjectMapper objectMapper = context.getBean(ObjectMapper.class);
        List<String> names = new ArrayList<>();
        definitions.forEach((beanName, definition) -> {
            JsonNode schema = assertDoesNotThrow(() -> objectMapper.readTree(definition.parametersJsonSchema()),
                    () -> "工具 " + beanName + " 的参数 Schema 不是合法 JSON");
            // 旧实现把定义经 ToolCodecAdapter 转成框架工具 spec 后再比对名字；codec 已随 LangChain4j 退役，
            // 模型请求现在直接读 ToolDefinition 自身，因此改为断言同一组「模型面契约」：
            // schema 是对象型 + 工具名非空，且名字与定义一一对应（末尾还断言名字不重不丢）。
            assertTrue(schema.isObject(), () -> "工具 " + beanName + " 的参数 Schema 必须是 JSON 对象");
            assertEquals("object", schema.path("type").asText(), () -> "工具 " + beanName + " 的 Schema 类型必须是 object");
            assertTrue(schema.path("properties").isObject(), () -> "工具 " + beanName + " 的 Schema 缺少 properties 对象");
            assertFalse(definition.name() == null || definition.name().isBlank(),
                    () -> "工具 " + beanName + " 的模型面名字不能为空");
            names.add(definition.name());
        });
        assertEquals(definitions.size(), new TreeSet<>(names).size(),
                "模型侧工具名必须与工具定义一一对应，不允许重名或丢失，实际=" + names);

        assertTrue(names.containsAll(List.of(ToolCatalog.EXECUTE_COMMAND, ToolCatalog.MANAGE_COMMAND,
                        ToolCatalog.READ_FILE, ToolCatalog.SEARCH_FILES, ToolCatalog.EDIT_FILE, ToolCatalog.WRITE_FILE,
                        ToolCatalog.DELETE_FILE, ToolCatalog.READ_IMAGE, ToolCatalog.GENERATE_IMAGE,
                        ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI, ToolCatalog.REQUIRE_CHOICE,
                        ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                        ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT,
                        ToolCatalog.CREATE_PLAN,
                        ToolCatalog.CREATE_CHECKLIST, ToolCatalog.GET_CURRENT_CHECKLIST, ToolCatalog.GET_CHECKLIST,
                        ToolCatalog.UPDATE_CHECKLIST_STEP, ToolCatalog.MODIFY_CHECKLIST, ToolCatalog.DELETE_CHECKLIST,
                        ToolCatalog.CREATE_SCHEDULED_TASK, ToolCatalog.LIST_SCHEDULED_TASKS,
                        ToolCatalog.UPDATE_SCHEDULED_TASK, ToolCatalog.DELETE_SCHEDULED_TASK)),
                "门禁必须覆盖全部基础工具，实际=" + names);

        // 注解工具的「精确集合」白名单：名字取自 ToolCatalog 常量（编译期即可发现改名/删除），
        // 数量由白名单自身推导，不再写裸数字 18/19——新增一个 @Tool 执行器时，
        // 这条断言会立刻指出来「你加的工具没进白名单」，而不是只报一句 expected:<19> but was:<20>。
        // 清单分六组，与 @Tool 的实际落点一一对应：
        //   基础工具 10 件（read/search/edit/write/delete/document/image 三件 + 终端两件）、执行清单 6 件、
        //   项目记忆 5 件（load_memory / search_wiki / write_wiki / edit_wiki / write_user_memory）、
        //   人工确认 1 件、协作 4 件、计划书 1 件、定时任务 4 件，合计 31。
        Set<String> expectedAnnotationTools = Set.of(ToolCatalog.EXECUTE_COMMAND, ToolCatalog.MANAGE_COMMAND,
                ToolCatalog.READ_FILE, ToolCatalog.READ_DOCUMENT, ToolCatalog.SEARCH_FILES,
                ToolCatalog.EDIT_FILE, ToolCatalog.WRITE_FILE,
                ToolCatalog.DELETE_FILE, ToolCatalog.READ_IMAGE, ToolCatalog.GENERATE_IMAGE,
                ToolCatalog.LOAD_MEMORY, ToolCatalog.SEARCH_WIKI,
                ToolCatalog.WRITE_WIKI, ToolCatalog.EDIT_WIKI, ToolCatalog.WRITE_USER_MEMORY, ToolCatalog.REQUIRE_CHOICE,
                ToolCatalog.CALL_SUB_AGENT, ToolCatalog.TERMINATE_SUB_AGENT,
                ToolCatalog.PEEK_TEAMMATE_STATE, ToolCatalog.SEND_MAIL_TO_AGENT,
                ToolCatalog.CREATE_PLAN,
                ToolCatalog.CREATE_CHECKLIST, ToolCatalog.GET_CURRENT_CHECKLIST, ToolCatalog.GET_CHECKLIST,
                ToolCatalog.UPDATE_CHECKLIST_STEP, ToolCatalog.MODIFY_CHECKLIST, ToolCatalog.DELETE_CHECKLIST,
                ToolCatalog.CREATE_SCHEDULED_TASK, ToolCatalog.LIST_SCHEDULED_TASKS,
                ToolCatalog.UPDATE_SCHEDULED_TASK, ToolCatalog.DELETE_SCHEDULED_TASK);
        Set<String> annotationTools = new TreeSet<>();
        definitions.forEach((beanName, definition) -> {
            if (definition.executor().getClass().isAnnotationPresent(Tool.class)) {
                annotationTools.add(definition.name());
            }
        });
        assertEquals(expectedAnnotationTools, annotationTools,
                "注解工具的集合必须与白名单精确一致（多一件=新工具忘了登记；少一件=@Tool 丢了）。"
                        + "白名单在 ApplicationContextAssemblyTest 里，按 ToolCatalog 常量维护。"
                        + "白名单=" + new TreeSet<>(expectedAnnotationTools) + "，实际=" + annotationTools);
        assertEquals(expectedAnnotationTools.size(), annotationTools.size(),
                "数量由白名单推导，白名单自身必须无重复：" + expectedAnnotationTools.size());
        // 不用裸数字：定义 Bean 只来自框架内核工具（MCP 三级入口 + Skill + 上下文压缩）。
        // compact_context 无 ToolCatalog 常量（实现在框架内核），只能写字面量，
        // 改框架侧名字时这里会红——这正是要的效果。
        Set<String> expectedDefinitionBeanNames = new TreeSet<>(Set.of("compact_context",
                ToolCatalog.SEARCH_TOOL, ToolCatalog.LIST_MCP_TOOLS, ToolCatalog.CALL_TOOL, ToolCatalog.READ_SKILL));
        Set<String> definitionBeanNames = new TreeSet<>();
        context.getBeansOfType(ToolDefinition.class).values()
                .forEach(definition -> definitionBeanNames.add(definition.name()));
        assertEquals(expectedDefinitionBeanNames, definitionBeanNames,
                "定义 Bean 的集合必须精确一致（多一件=新工具没登记；少一件=有人把它改成了 @Tool）。"
                        + "白名单在 ApplicationContextAssemblyTest 里维护。");
        definitions.values().stream()
                .filter(definition -> definition.executor().getClass().isAnnotationPresent(Tool.class))
                .forEach(definition -> assertTrue(context.getBeansOfType(ToolExecutor.class).values().stream()
                                .anyMatch(executor -> executor == definition.executor()),
                        "注解工具必须绑定容器管理的执行器: " + definition.name()));
    }

    @Test
    @DisplayName("③ 无循环依赖：整图刷新成功即证明 SendMailToAgentTool/ToolConfig → ExecutionResumeCoordinator 这条新边不成环")
    void fullContextLoadsWithoutCircularDependency() {
        // 能走到这里，说明 ApplicationContext 已完全 refresh 成功（含构造成环检测）。
        assertNotNull(context.getBean(LoopInterceptorProcessor.class));
        assertNotNull(context.getBean(SendMailToAgentTool.class));
    }

    /**
     * 上下文压缩遥测的接线守卫。
     *
     * <p>框架已把压缩事件（{@code ContextUpdateEvent}）从生命周期发布器搬到 {@code ContextEventPublisher}，
     * 而业务侧这两个监听器的单测都是<b>直接调回调</b>，接线断了照样全绿 —— 生产上表现为压缩提示与用量回落
     * 静默消失。这里只断言容器的真实装配，任何一环被拆掉都会红。</p>
     */
    @Test
    @DisplayName("⑤ 压缩遥测接线：唯一的 ContextEventPublisher、两个业务 ContextListener 在链上且各自覆写回调")
    void compactionTelemetryIsWiredToBusinessContextListeners() {
        Map<String, ContextEventPublisher> publishers = context.getBeansOfType(ContextEventPublisher.class);
        assertEquals(Set.of("contextEventPublisher"), publishers.keySet(),
                "上下文事件发布器必须唯一且来自框架自动配置；多一个就是有人自建了空链 publisher，"
                        + "压缩遥测会分叉到无人消费的那条。实际=" + publishers.keySet());
        ContextEventPublisher publisher = publishers.get("contextEventPublisher");

        List<ContextListener> chain = publisher.getListeners();
        assertTrue(chain.contains(context.getBean(AgentEventListener.class)),
                "AgentEventListener 必须在 ContextEventPublisher 的监听器链上，否则 CONTEXT_UPDATE 到不了 SSE，"
                        + "前端压缩提示与用量回落全部消失。实际链=" + describeChain(chain));
        assertTrue(chain.contains(context.getBean(TurnViewRuntimeListener.class)),
                "TurnViewRuntimeListener 必须在 ContextEventPublisher 的监听器链上，"
                        + "否则压缩期间的整轮用量快照不再推送。实际链=" + describeChain(chain));
        assertDeclaresContextUpdated(AgentEventListener.class);
        assertDeclaresContextUpdated(TurnViewRuntimeListener.class);

        // 遥测的源头：容器里的用量上报器与两个压缩器必须共用同一个发布器，
        // 任何一个自建 publisher（测试里常见的 new ContextEventPublisher(List.of())）都会让事件掉进空链。
        ContextUsageReporter reporter = context.getBean(ContextUsageReporter.class);
        assertSame(publisher, ReflectionTestUtils.getField(reporter, "publisher"),
                "ContextUsageReporter 必须持有容器里的 ContextEventPublisher，不得自建");
        assertSame(reporter, ReflectionTestUtils.getField(context.getBean(DefaultContextPruner.class), "usage"),
                "本地剪枝压缩器必须共用容器里的 ContextUsageReporter，否则 PRUNE 阶段的遥测不会发出");
        assertSame(reporter, ReflectionTestUtils.getField(context.getBean("modelCompacter"), "usage"),
                "模型深压缩器必须共用容器里的 ContextUsageReporter，否则 SUMMARY 阶段的遥测不会发出");
    }

    /** 监听器必须自己覆写回调；只继承空默认实现时，它在链上也只是空转。 */
    private static void assertDeclaresContextUpdated(Class<?> type) {
        Method callback = assertDoesNotThrow(() -> type.getMethod("onContextUpdated", ContextUpdateEvent.class));
        assertEquals(type, callback.getDeclaringClass(),
                type.getSimpleName() + " 必须自己覆写 onContextUpdated（继承空默认实现等于没接）");
    }

    /** 断言失败时打印真实监听器链，避免只看到一句「expected true」。 */
    private static String describeChain(List<ContextListener> chain) {
        List<String> names = new ArrayList<>();
        for (ContextListener listener : chain) {
            names.add(listener.getClass().getSimpleName());
        }
        return names.toString();
    }
}

