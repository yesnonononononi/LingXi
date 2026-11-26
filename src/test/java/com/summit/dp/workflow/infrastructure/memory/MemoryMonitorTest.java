package com.summit.dp.workflow.infrastructure.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.core.compact.TokenEstimator;
import com.summit.core.compact.Tokenizer;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.SystemMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.*;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import com.summit.dp.workspace.application.convert.LingXiWorkspaceSpec;
import com.summit.harness.springbootautoconfigure.config.InterceptorConfig;
import com.summit.harness.springbootautoconfigure.config.execution.ExecutionRuntimeConfig;
import com.summit.harness.springbootautoconfigure.loop.LoopInterceptorHandler;
import com.summit.runtime.loop.LoopInterceptorFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class MemoryMonitorTest {
    private static final String PROJECT_MEMORY = ".lingxi/memory/consistent/memory.md";

    @TempDir
    Path directory;
    private Path globalMemory;
    private Path projectRoot;
    private TokenEstimator estimator;

    @BeforeEach
    void setUp() throws IOException {
        globalMemory = directory.resolve("global/memory.md");
        projectRoot = Files.createDirectories(directory.resolve("project"));
        estimator = mock(TokenEstimator.class);
        when(estimator.estimateText(anyString())).thenAnswer(invocation -> invocation.<String>getArgument(0).length() * 2);
    }

    @Test
    void userLimitOnlyRemindsAboveTheBoundary() throws IOException {
        write(globalMemory, "a".repeat(10));
        assertTrue(monitor().checkMemoryLimits().isEmpty());
        write(globalMemory, "a".repeat(11));
        List<SystemMessageEntity> reminders = monitor().checkMemoryLimits();
        assertEquals(1, reminders.size());
        assertTrue(reminders.getFirst().text().contains("用户长期记忆文件：" + globalMemory));
        assertTrue(reminders.getFirst().text().contains("当前估算 22 token，上限 20 token"));
    }

    @Test
    void missingFilesAndDisabledLimitsDoNotReadContent() throws IOException {
        assertTrue(monitor().checkMemoryLimits().isEmpty());
        write(globalMemory, "超限".repeat(20));
        write(projectRoot.resolve(PROJECT_MEMORY), "超限".repeat(20));
        MemoryMonitor disabled = new MemoryMonitor(estimator, globalMemory.toString(), 0);
        assertTrue(disabled.checkMemoryLimits().isEmpty());
        verifyNoInteractions(estimator);
    }

    @Test
    void legacyProjectFileAndWikiBodiesAreNotLoadedByTheUserMemoryMonitor() throws IOException {
        write(projectRoot.resolve(PROJECT_MEMORY), "旧单文件".repeat(1000));
        write(projectRoot.resolve(".lingxi/memory/wiki/storage.md"), "模块正文".repeat(1000));
        assertTrue(monitor().checkMemoryLimits().isEmpty());
        verifyNoInteractions(estimator);
    }



    @Test
    void unreadableUserMemoryDoesNotBlockTheConversation() throws IOException {
        write(globalMemory, "placeholder");
        Files.write(globalMemory, new byte[] { (byte) 0xc3, 0x28 });
        assertTrue(monitor().checkMemoryLimits().isEmpty());
    }

    @Test
    void loopHookChecksUserMemoryAndDoesNotAppendAgainOnTheNextRound() throws IOException {
        write(globalMemory, "b".repeat(11));
        Execution execution = execution(projectRoot);
        AtomicInteger appends = new AtomicInteger();
        LoopContext context = context(execution, appends);
        MemoryMonitorInterceptor interceptor = new MemoryMonitorInterceptor(monitor());

        assertSame(InterceptorResult.NONE, interceptor.onBeforeModelInvoke(context));
        assertEquals(3, execution.getMessages().size());
        assertTrue(execution.getMessages().getLast().text().contains(globalMemory.toString()));
        interceptor.onBeforeModelInvoke(context);
        assertEquals(1, appends.get());
        assertEquals(3, execution.getMessages().size());
    }

    @Test
    void fileChangesReplaceRemindersAndCompactedFilesRemoveThemWithoutTouchingUserText() throws IOException {
        write(globalMemory, "b".repeat(11));
        Execution execution = execution(projectRoot);
        MemoryMonitorInterceptor interceptor = new MemoryMonitorInterceptor(monitor());
        LoopContext context = context(execution, new AtomicInteger());
        interceptor.onBeforeModelInvoke(context);
        String first = execution.getMessages().getLast().text();
        UserMessageEntity user = UserMessageEntity.from(first);
        execution.getMessages().add(user);

        write(globalMemory, "b".repeat(12));
        interceptor.onBeforeModelInvoke(context);
        assertEquals(4, execution.getMessages().size());
        assertTrue(execution.getMessages().getLast().text().contains("当前估算 24 token"));
        write(globalMemory, "b".repeat(10));
        interceptor.onBeforeModelInvoke(context);
        assertEquals(3, execution.getMessages().size());
        assertEquals(List.of("业务规则", "用户任务", first), execution.getMessages().stream().map(Message::text).toList());
        assertSame(user, execution.getMessages().getLast());
    }

    @Test
    void checkpointRestoreKeepsDeduplicationAndMissingContextGetsTheReminderAgain() throws IOException {
        write(globalMemory, "b".repeat(11));
        Execution execution = execution(projectRoot);
        MemoryMonitorInterceptor interceptor = new MemoryMonitorInterceptor(monitor());
        interceptor.onBeforeModelInvoke(context(execution, new AtomicInteger()));
        ObjectMapper mapper = new JsonConfig().objectMapper();
        Execution restored = mapper.readValue(mapper.writeValueAsString(execution), Execution.class);
        AtomicInteger appends = new AtomicInteger();
        MemoryMonitorInterceptor resumed = new MemoryMonitorInterceptor(monitor());
        resumed.onBeforeModelInvoke(context(restored, appends));
        assertEquals(0, appends.get());
        assertEquals(3, restored.getMessages().size());

        restored.setMessages(new ArrayList<>(restored.getMessages().subList(0, 2)));
        resumed.onBeforeModelInvoke(context(restored, appends));
        assertEquals(1, appends.get());
        assertEquals(3, restored.getMessages().size());
    }



    @Test
    void loopHookWithoutWorkspaceStillChecksGlobalAndAppendFailureIsNotSwallowed() throws IOException {
        write(globalMemory, "a".repeat(11));
        Execution execution = execution(null);
        MemoryMonitorInterceptor interceptor = new MemoryMonitorInterceptor(monitor());
        interceptor.onBeforeModelInvoke(context(execution, new AtomicInteger()));
        assertEquals(3, execution.getMessages().size());
        assertTrue(execution.getMessages().getLast().text().contains("用户长期记忆文件"));

        Execution fresh = execution(null);
        LoopContext failing = LoopContext.withCompactionCounter(LoopMessages.builder().execution(fresh).build(), null, () -> 0, null, messages -> { throw new IllegalStateException("注入失败"); });
        assertThrows(IllegalStateException.class, () -> interceptor.onBeforeModelInvoke(failing));
    }

    @Test
    void realYamlSeparatesThreeMemoryLayersAndRemovesTheOldProjectFileConfiguration() throws IOException {
        write(globalMemory, "a".repeat(1501));
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            for (PropertySource<?> source : new YamlPropertySourceLoader().load("应用配置", new ClassPathResource("application.yaml"))) {
                context.getEnvironment().getPropertySources().addLast(source);
            }
            assertEquals("3000", context.getEnvironment().getProperty("lingxi.memory.user.max-tokens"));
            assertEquals(".lingxi/memory/wiki", context.getEnvironment().getProperty("lingxi.memory.wiki.relative-location"));
            assertEquals(".lingxi/memory/work", context.getEnvironment().getProperty("lingxi.memory.work.relative-location"));
            assertTrue(context.getEnvironment().getProperty("lingxi.memory.user.location").endsWith("/.lingxi/memory/user/memory.md"));
            assertNull(context.getEnvironment().getProperty("lingxi.memory.project.relative-location"));
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("记忆测试", Map.of(
                    "lingxi.memory.user.location", globalMemory.toString(), "lingxi.memory.user.max-tokens", 2000)));
            context.registerBean(PropertySourcesPlaceholderConfigurer.class);
            context.registerBean(TokenEstimator.class, () -> estimator);
            context.register(MemoryMonitor.class, MemoryMonitorInterceptor.class, AgentsMdLoader.class);
            context.refresh();
            List<SystemMessageEntity> reminders = context.getBean(MemoryMonitor.class).checkMemoryLimits();
            assertEquals(1, reminders.size());
            assertTrue(reminders.getFirst().text().contains("上限 2000 token"));
            assertEquals("false", context.getEnvironment().getProperty("lingxi.memory.reminder.enabled"));
            assertTrue(context.getBeansOfType(MemoryMonitorInterceptor.class).isEmpty(),
                    "容量提醒默认不得注册：它每轮改写历史会打断前缀缓存");
            assertTrue(context.getBeansOfType(LoopInterceptor.class).isEmpty());
            String instructions = context.getEnvironment().getProperty("lingxi.memory.instructions");
            assertTrue(instructions.contains(globalMemory.toString()));
            assertTrue(instructions.contains("模块名.md"));
            assertTrue(instructions.contains(".lingxi/memory/wiki"));
            assertTrue(instructions.contains(".lingxi/memory/work/yyyy-MM-dd.md"));
            assertTrue(instructions.contains("search_wiki"));
            assertTrue(instructions.contains("load_memory"));
            assertTrue(instructions.contains("最多提供 30 条"));
        }
    }

    private MemoryMonitor monitor() {
        return new MemoryMonitor(estimator, globalMemory.toString(), 20);
    }

    @Test
    void disabledReminderSwitchKeepsTheHookOutOfTheLoop() throws IOException {
        write(globalMemory, "b".repeat(11));
        try (AnnotationConfigApplicationContext spring = annotationContext(false)) {
            LoopInterceptorProcessor processor = spring.getBean(LoopInterceptorProcessor.class);
            LoopInterceptorFactory factory = spring.getBean(LoopInterceptorFactory.class);
            spring.getBean(LoopInterceptorHandler.class).run(new DefaultApplicationArguments());
            assertNull(factory.get().get("memoryMonitorInterceptor"),
                    "开关关闭时不得注册提醒钩子，否则每轮都会改写历史消息");
            assertTrue(spring.getBeansOfType(MemoryMonitorInterceptor.class).isEmpty());

            Execution execution = execution(projectRoot);
            AtomicInteger appends = new AtomicInteger();
            processor.onBeforeModelInvoke(context(execution, appends));
            assertEquals(0, appends.get());
            assertEquals(List.of("业务规则", "用户任务"), execution.getMessages().stream().map(Message::text).toList());
        }
    }

    @Test
    void enablingTheReminderSwitchRestoresTheHook() throws IOException {
        write(globalMemory, "b".repeat(11));
        try (AnnotationConfigApplicationContext spring = annotationContext(true)) {
            LoopInterceptorProcessor processor = spring.getBean(LoopInterceptorProcessor.class);
            LoopInterceptorFactory factory = spring.getBean(LoopInterceptorFactory.class);
            assertFalse(factory.get().containsKey("memoryMonitorInterceptor"));
            spring.getBean(LoopInterceptorHandler.class).run(new DefaultApplicationArguments());
            LoopInterceptor registered = factory.get().get("memoryMonitorInterceptor");
            assertNotNull(registered);
            assertEquals(-825, registered.order());
            assertFalse(registered.catchErr());

            Execution execution = execution(projectRoot);
            AtomicInteger appends = new AtomicInteger();
            LoopContext payload = context(execution, appends);
            assertSame(InterceptorResult.NONE, processor.onBeforeModelInvoke(payload));
            assertEquals(3, execution.getMessages().size());
            assertTrue(execution.getMessages().getLast().text().contains(globalMemory.toString()));
            processor.onBeforeModelInvoke(payload);
            assertEquals(1, appends.get());

            write(globalMemory, "b".repeat(10));
            processor.onBeforeModelInvoke(payload);
            assertEquals(List.of("业务规则", "用户任务"), execution.getMessages().stream().map(Message::text).toList());
        }
    }

    @Test
    void annotatedMemoryHookPropagatesAppendFailuresThroughTheProcessor() throws IOException {
        write(globalMemory, "b".repeat(11));
        try (AnnotationConfigApplicationContext spring = annotationContext(true)) {
            spring.getBean(LoopInterceptorHandler.class).run(new DefaultApplicationArguments());
            Execution execution = execution(projectRoot);
            IllegalStateException failure = new IllegalStateException("注入失败");
            LoopContext payload = LoopContext.withCompactionCounter(LoopMessages.builder().execution(execution).build(), new ExecutionControlSignal(execution.getId()), () -> 0, null, messages -> { throw failure; });

            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> spring.getBean(LoopInterceptorProcessor.class).onBeforeModelInvoke(payload)));
        }
    }

    private AnnotationConfigApplicationContext annotationContext(boolean reminderEnabled) {
        AnnotationConfigApplicationContext spring = new AnnotationConfigApplicationContext();
        if (reminderEnabled) {
            spring.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                    "容量提醒开关", Map.of("lingxi.memory.reminder.enabled", "true")));
        }
        spring.registerBean(MemoryMonitor.class, this::monitor);
        spring.registerBean(Tokenizer.class, () -> mock(Tokenizer.class));
        spring.register(MemoryMonitorInterceptor.class, InterceptorConfig.class);
        spring.registerBean(LoopInterceptorProcessor.class, () -> new ExecutionRuntimeConfig()
                .defaultLoopInterceptorProcessor(spring.getBean(LoopInterceptorFactory.class)));
        spring.refresh();
        return spring;
    }

    private Execution execution(Path root) {
        AgentRequest request = AgentRequest.builder().workspaceSpec(root == null ? null
                : new LingXiWorkspaceSpec("local", root.toString(), Map.of())).build();
        return Execution.builder().id("101").agentRequest(request).messages(new ArrayList<>(List.of(
                SystemMessageEntity.builder().text("业务规则").build(), UserMessageEntity.from("用户任务")))).build();
    }

    private LoopContext context(Execution execution, AtomicInteger appends) {
        return LoopContext.withCompactionCounter(LoopMessages.builder().execution(execution).build(), new ExecutionControlSignal(execution.getId()), () -> 0, null, messages -> {
                    appends.incrementAndGet();
                    execution.getMessages().addAll(messages);
                });
    }

    private void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
