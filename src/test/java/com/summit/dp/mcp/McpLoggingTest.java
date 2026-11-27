package com.summit.dp.mcp;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.OutputStreamAppender;
import ch.qos.logback.core.read.ListAppender;
import ch.qos.logback.core.status.Status;
import com.summit.dp.shared.logging.ExceptionMessageAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MarkerFactory;
import org.slf4j.event.KeyValuePair;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class McpLoggingTest {

    @TempDir
    Path logDirectory;

    private LoggerContext context;
    private final ByteArrayOutputStream consoleOutput = new ByteArrayOutputStream();

    @AfterEach
    void stopLogging() {
        if (context != null) context.stop();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "mcp.McpSessionFactory",
            "mcp.transport.McpStdioTransportBuilder",
            "io.modelcontextprotocol.client.McpSyncClient",
            "io.modelcontextprotocol.client.transport.StdioClientTransport",
            "com.summit.dp.mcp.infrastructure.McpManager"
    })
    void consoleAndFileRenderOnlyMcpExceptionMessage(String loggerName) throws Exception {
        IllegalStateException failure = new IllegalStateException("connection unavailable",
                new IllegalArgumentException("nested cause detail"));
        failure.addSuppressed(new IllegalStateException("suppressed detail"));
        context.getLogger(loggerName).warn("MCP health check failed", failure);

        for (String output : readOutputs()) {
            // A 修复后的契约：外层消息打头，再按「 <- 类名: 消息」补 cause 链；
            // 仍然只有一行、不带堆栈，且不写 suppressed（这里不展开兄弟异常）。
            assertTrue(output.endsWith("MCP health check failed, error=connection unavailable"
                    + " <- java.lang.IllegalArgumentException: nested cause detail" + System.lineSeparator()), output);
            assertEquals(1, output.lines().count(), output);
            assertFalse(output.contains("IllegalStateException"), output);
            assertFalse(output.contains("suppressed detail"), output);
            assertFalse(output.contains("\tat "), output);
        }
    }

    @Test
    void otherFailuresKeepTheirFullStackInBothOutputs() throws Exception {
        context.getLogger("com.summit.dp.workflow.ChatService").error("Chat failed",
                new IllegalStateException("chat unavailable", new IllegalArgumentException("nested cause detail")));

        for (String output : readOutputs()) {
            assertTrue(output.contains("IllegalStateException: chat unavailable"), output);
            assertTrue(output.contains("Caused by: java.lang.IllegalArgumentException: nested cause detail"), output);
            assertTrue(output.contains("\tat "), output);
        }
    }

    @Test
    void mcpLogWithoutExceptionDoesNotAppendAnError() throws Exception {
        context.getLogger("mcp.McpSessionFactory").warn("Protocol detection timed out");

        for (String output : readOutputs()) {
            assertTrue(output.endsWith("Protocol detection timed out" + System.lineSeparator()), output);
            assertEquals(1, output.lines().count(), output);
        }
    }

    @Test
    void mcpInfoGoesOnlyToConsoleAndRoutingKeepsOriginalFailure() throws Exception {
        Logger logger = context.getLogger("mcp.McpSessionFactory");
        ListAppender<ILoggingEvent> originalEvents = new ListAppender<>();
        originalEvents.start();
        logger.addAppender(originalEvents);
        logger.info("MCP connected");
        assertTrue(consoleOutput.toString(StandardCharsets.UTF_8).contains("MCP connected"));
        assertEquals("", Files.readString(logDirectory.resolve("warn-error.log")));

        logger.warn("MCP health check failed", new IllegalStateException("connection unavailable"));
        assertNotNull(originalEvents.list.getLast().getThrowableProxy());
        assertEquals("MCP health check failed", originalEvents.list.getLast().getFormattedMessage());
        for (String output : readOutputs()) {
            assertEquals(1, output.lines().filter(line -> line.contains("MCP health check failed")).count(), output);
            assertFalse(output.contains("\tat "), output);
        }
    }

    @Test
    void messageAppenderKeepsTheCauseChainSoAnInitializationFailureStaysDiagnosable() {
        ExceptionMessageAppender appender = new ExceptionMessageAppender();
        ListAppender<ILoggingEvent> output = new ListAppender<>();
        appender.setContext(context);
        output.start();
        appender.addAppender(output);
        appender.start();
        try {
            // 真实故障形状：外层只说“初始化失败”，根因在两三层之下（握手被断、读超时）。
            IllegalStateException failure = new IllegalStateException(
                    "Client failed to initialize by explicit API call",
                    new IOException("handshake closed", new SocketTimeoutException("Read timed out")));
            LoggingEvent source = new LoggingEvent(getClass().getName(), context.getLogger("mcp.McpSessionFactory"),
                    Level.WARN, "MCP server github connection failed", failure, new Object[]{});
            appender.doAppend(source);

            assertEquals(1, output.list.size());
            String rendered = output.list.getFirst().getFormattedMessage();
            assertTrue(rendered.startsWith("MCP server github connection failed, error="), rendered);
            assertTrue(rendered.contains("Client failed to initialize by explicit API call"), rendered);
            assertTrue(rendered.contains("java.io.IOException: handshake closed"), rendered);
            assertTrue(rendered.contains("java.net.SocketTimeoutException: Read timed out"), rendered);
            assertFalse(rendered.contains("\tat "), rendered);
        } finally {
            appender.stop();
            output.stop();
        }
    }

    @Test
    void messageAppenderWorksForAnyLoggerAndPreservesEventMetadata() {
        ExceptionMessageAppender appender = new ExceptionMessageAppender();
        ListAppender<ILoggingEvent> output = new ListAppender<>();
        appender.setContext(context);
        output.start();
        appender.addAppender(output);
        appender.start();
        try {
            LoggingEvent source = new LoggingEvent(getClass().getName(), context.getLogger("unrelated.component"),
                    Level.WARN, "Request {} failed", new IllegalStateException("unavailable"), new Object[]{"ping"});
            source.setThreadName("health-check");
            source.setInstant(Instant.parse("2026-10-27T00:00:00.123456789Z"));
            source.setSequenceNumber(7);
            source.setMDCPropertyMap(Map.of("connection", "first"));
            source.addMarker(MarkerFactory.getMarker("connection"));
            source.addKeyValuePair(new KeyValuePair("server", "first"));
            source.setCallerData(new StackTraceElement[]{new StackTraceElement("HealthCheck", "run", "HealthCheck.java", 12)});

            appender.doAppend(source);

            assertEquals(1, output.list.size());
            ILoggingEvent rendered = output.list.getFirst();
            assertNull(rendered.getThrowableProxy());
            assertEquals("Request ping failed, error=unavailable", rendered.getFormattedMessage());
            assertEquals(source.getLoggerName(), rendered.getLoggerName());
            assertEquals(source.getLevel(), rendered.getLevel());
            assertEquals(source.getInstant(), rendered.getInstant());
            assertEquals(source.getSequenceNumber(), rendered.getSequenceNumber());
            assertEquals(source.getThreadName(), rendered.getThreadName());
            assertEquals(source.getLoggerContextVO(), rendered.getLoggerContextVO());
            assertEquals(source.getMDCPropertyMap(), rendered.getMDCPropertyMap());
            assertEquals(source.getMarkerList(), rendered.getMarkerList());
            assertEquals(source.getKeyValuePairs(), rendered.getKeyValuePairs());
            assertArrayEquals(source.getCallerData(), rendered.getCallerData());
            assertNotNull(source.getThrowableProxy());
            assertEquals("Request ping failed", source.getFormattedMessage());
        } finally {
            appender.stop();
            output.stop();
        }
    }

    @Test
    void defaultProfileDoesNotEnableDevInfoFile() {
        Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        assertNotNull(root.getAppender("CONSOLE"));
        assertNotNull(root.getAppender("WARN_ERROR_FILE"));
        assertNull(root.getAppender("DEV_INFO_FILE"));
        assertFalse(Files.exists(logDirectory.resolve("backend-dev.log")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "dev"})
    void devProfilesEnableDevInfoFileWithoutLogbackWarnings(String profile) throws Exception {
        Path profileDir = logDirectory.resolve(profile);
        LoggerContext devContext = configureContext(profileDir, profile);
        try {
            assertNoLogbackWarnings(devContext);
            Logger root = devContext.getLogger(Logger.ROOT_LOGGER_NAME);
            assertNotNull(root.getAppender("CONSOLE"));
            assertNotNull(root.getAppender("WARN_ERROR_FILE"));
            assertNotNull(root.getAppender("DEV_INFO_FILE"));
            assertTrue(root.getAppender("DEV_INFO_FILE").isStarted());

            devContext.getLogger("com.summit.dp.workflow.ChatService").info("dev profile info message");

            assertTrue(Files.readString(profileDir.resolve("backend-dev.log")).contains("dev profile info message"));
            assertEquals("", Files.readString(profileDir.resolve("warn-error.log")));
        } finally {
            devContext.stop();
        }
    }

    @BeforeEach
    void configureLogging() throws Exception {
        context = configureContext(logDirectory);
        assertNoLogbackWarnings(context);
        OutputStreamAppender<ILoggingEvent> console = (OutputStreamAppender<ILoggingEvent>)
                context.getLogger(Logger.ROOT_LOGGER_NAME).getAppender("CONSOLE");
        assertNotNull(console);
        assertTrue(console.isStarted());
        console.setOutputStream(consoleOutput);
    }

    private LoggerContext configureContext(Path dir, String... activeProfiles) throws Exception {
        LoggerContext loggerContext = new LoggerContext();
        loggerContext.setMDCAdapter(new LogbackMDCAdapter());
        MockEnvironment environment = new MockEnvironment()
                .withProperty("lingxi.log.dir", dir.toString());
        if (activeProfiles.length > 0) {
            environment.setActiveProfiles(activeProfiles);
        }
        // 通过真实 logger 路由验证，避免只测编码器而漏掉重复传播或文件过滤。
        Class<?> configuratorType = Class.forName("org.springframework.boot.logging.logback.SpringBootJoranConfigurator");
        Constructor<?> constructor = configuratorType.getDeclaredConstructor(LoggingInitializationContext.class);
        constructor.setAccessible(true);
        JoranConfigurator configurator = (JoranConfigurator) constructor.newInstance(
                new LoggingInitializationContext(environment));
        configurator.setContext(loggerContext);
        configurator.doConfigure(getClass().getResource("/logback-spring.xml"));
        return loggerContext;
    }

    private void assertNoLogbackWarnings(LoggerContext loggerContext) {
        List<Status> warnings = loggerContext.getStatusManager().getCopyOfStatusList().stream()
                .filter(status -> status.getLevel() >= Status.WARN)
                .toList();
        assertTrue(warnings.isEmpty(), () -> "Unexpected logback warnings: " + warnings);
    }

    private List<String> readOutputs() throws Exception {
        return List.of(consoleOutput.toString(StandardCharsets.UTF_8),
                Files.readString(logDirectory.resolve("warn-error.log")));
    }
}
