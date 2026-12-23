package com.summit.lx.mcp.infrastructure;

import com.summit.core.conf.McpConfig;
import com.summit.core.mcp.McpSession;
import com.summit.core.mcp.McpSessionType;
import com.summit.core.mcp.McpToolScope;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecutor;
import com.summit.ddd.utils.RetryUtil;
import com.summit.lx.mcp.application.service.McpAuthorizationGateway;
import com.summit.lx.mcp.application.service.McpConfigAssembler;
import com.summit.lx.mcp.application.service.McpConnectionRegistry;
import com.summit.lx.mcp.application.service.McpSessionRegistry;
import com.summit.lx.mcp.application.vo.McpConnectionStateVO;
import com.summit.lx.mcp.application.vo.McpConnectionVO;
import com.summit.lx.mcp.domain.model.Mcp;
import com.summit.lx.mcp.domain.model.McpToolNaming;
import com.summit.lx.mcp.domain.repository.McpRepository;
import com.summit.lx.mcp.infrastructure.oauth.McpAuthorizationRequiredException;
import com.summit.lx.shared.exception.ClientException;
import io.modelcontextprotocol.client.transport.McpHttpClientTransportAuthorizationException;
import jakarta.annotation.PreDestroy;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import com.summit.harness.net.mcp.McpSessionFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * MCP 暂不进入工作区沙箱，请求统一复用进程级连接。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpManager implements McpConnectionRegistry, McpSessionRegistry {

    /** 启动期重试次数（不含首次）；仍失败就等下一次「保存配置」或重启。 */
    private static final int STARTUP_RETRY_TIMES = 2;
    /** 退避基数，RetryUtil 会在此基础上取 0~基数 的随机抖动，避免多个 server 同时重试。 */
    private static final long STARTUP_RETRY_BASIC_DELAY_MILLIS = 2_000L;
    private static final int STARTUP_RETRY_MULTIPLE = 2;
    private static final long STARTUP_RETRY_MAX_DELAY_MILLIS = 60_000L;
    /** 需要授权时给用户看的话：说清该做什么，而不是让人去查网络 */
    private static final String AUTHORIZATION_HINT = "该服务需要登录授权";
    private final McpRepository repository;
    private final McpConfigAssembler assembler;
    private final McpSessionFactory sessionFactory;
    private final McpAuthorizationGateway authorizationGateway;
    private final Map<Long, PooledSession> sessions = new ConcurrentSkipListMap<>();
    // 每个 id 一把锁：注册是 I/O 密集的，共用一把锁会让卡住的 server 把整批排队拖死。
    private final Map<Long, Object> registrationLocks = new ConcurrentHashMap<>();
    // 最近一次注册失败的原因；只在同 id 锁内写，成功或移除时清掉。
    private final Map<Long, String> failures = new ConcurrentHashMap<>();
    // 需要用户授权才可能连上的 id：这一档不重试，重试只会重复 401 并反复拉起浏览器。
    private final Set<Long> authorizationRequired = ConcurrentHashMap.newKeySet();
    // 读锁=注册/移除并行，写锁=关闭整体排除，避免连接在关闭过程中被发布出去。
    private final ReadWriteLock lifecycle = new ReentrantReadWriteLock();
    private final ExecutorService executorService = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean closed = false;

    // JSON 配置首次读取会迁移数据库记录，必须等建表与迁移完成。
    @EventListener(ApplicationReadyEvent.class)
    public void connect() {
        // 并发提交，失败只记日志：启动不能被远端 MCP 拖住。
        repository.findEnabled().forEach(model -> CompletableFuture.runAsync(() -> {
            try {
                // 启动期一次抖动不该让 server 在整个进程生命周期缺席（注册只有启动和保存配置两个入口）。
                // 握手中断这类瞬态失败实测重试即成功，所以补两次而不是一次；退避带抖动，不会同步轰同一端点。
                // 上限仍是两次：连接失败本身可能已经耗掉整个初始化预算，重试太多会把启动拖成几分钟。
                // 「需要授权」不在重试范围内：它不会自愈，重试只会重复 401 并反复拉起浏览器。
                RetryUtil.retry(new RetryUtil.RetryConf<>(STARTUP_RETRY_BASIC_DELAY_MILLIS, STARTUP_RETRY_TIMES,
                        STARTUP_RETRY_MULTIPLE, STARTUP_RETRY_MAX_DELAY_MILLIS, TimeUnit.MILLISECONDS,
                        () -> () -> {
                            register(model.getId());
                            return null;
                        },
                        null, null,
                        failure -> !isAuthorizationFailure(failure)));
            } catch (Exception failure) {
                // 必须把 throwable 交给 logback：MCP 专用 appender 会把 cause 链压成一行「<- 类名: 消息」，
                // 只打 getMessage() 的话，SDK 的通用句会把 SSL/超时这些真因全部吞掉。
                log.warn("初始化 MCP 连接失败: id={}, name={}", model.getId(), model.getName(), failure);
            }
        }, executorService));
    }



    @Override
    public McpConnectionVO connect(McpConfig.MCP server) {
        throwIf(server == null, "MCP 连接配置不能为空");
        long started = System.nanoTime();
        // 测试连接独立关闭，不能改变已有执行使用的共享连接。
        // 报「服务端原名」而不是 tools()：后者带本地的 mcp_<server>_ 前缀，运维要的是服务自己声明的名字。
        try (McpSession session = sessionFactory.openSession(server)) {
            List<String> names = session.serverToolNames();
            return new McpConnectionVO(names.size(), names, (System.nanoTime() - started) / 1_000_000L);
        } catch (Exception failure) {
            log.warn("测试 MCP 连接失败: name={}", server.name(), failure);
            throw resolveConnectFailure(server, failure);
        }
    }

    /**
     * 连接失败的两种可能必须分开报：被拒绝时该做的是授权，套上「请检查地址、命令、凭据」只会把人
     * 引到网络排查上。
     */
    private ClientException resolveConnectFailure(McpConfig.MCP server, Throwable failure) {
        if (isAuthorizationFailure(failure)) {
            return new McpAuthorizationRequiredException(server.name(),
                    authorizationGateway.resolveAuthorizationUrl(server.name()), failure);
        }
        return new ClientException("MCP 连接测试失败，请检查服务地址、启动命令、凭据和超时设置", failure);
    }

    /** @return 失败链里是否有「凭据被拒绝」——只有它不是网络问题 */
    private static boolean isAuthorizationFailure(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof McpHttpClientTransportAuthorizationException) return true;
            if (current.getCause() == current) break;
        }
        return false;
    }

    @Override
    public void register(Long id) {
        throwIf(id == null, "MCP 配置标识不能为空");
        lifecycle.readLock().lock();
        try {
            if (closed) return;
            synchronized (resolveRegistrationLock(id)) {
                if (closed) return;
                registerLocked(id, true);
            }
        } finally {
            lifecycle.readLock().unlock();
        }
    }

    private void registerLocked(Long id) {
        registerLocked(id, false);
    }

    /**
     * @param allowAuthorizationRetry 401 之后错误处理器可能已经静默续期成功，而 SDK 无法用新凭据重放
     *                                旧请求，只能重建一次连接。只留一层，避免拿着坏令牌无限重建。
     */
    private void registerLocked(Long id, boolean allowAuthorizationRetry) {
        // 同 id 串行时重新读取已保存配置，避免并发保存把旧配置重新发布。
        Mcp model = repository.findById(id).orElse(null);
        if (model == null || !model.enabled()) {
            remove(id);
            return;
        }
        McpConfig.MCP server;
        try {
            server = assembler.toServer(model);
        } catch (IllegalArgumentException invalid) {
            // 装配阶段就能判定的配置错误（例如 SSE 已没有可用的客户端传输）：原样告诉用户该怎么改，
            // 不要套上「连接失败」的文案，那会把人引到网络排查上。
            remove(id);
            failures.put(id, invalid.getMessage());
            throw new ClientException(invalid.getMessage(), invalid);
        }
        PooledSession current = sessions.get(id);
        if (current != null && current.server().equals(server)) return;

        if (needsAuthorizationFirst(model, server)) {
            // 从没授权过的 oauth 服务握手必然 401：保存配置这一步用户还没有授权入口，
            // 打过去只会把「已保存」变成一条红字。只登记需求，等用户点「去授权」再连。
            closeQuietly(sessions.remove(id));
            authorizationRequired.add(id);
            log.info("MCP 服务尚未授权，跳过连接: id={}, name={}", id, server.name());
            return;
        }

        McpSession candidate = null;
        try {
            // 共享连接的 REUSE 语义与工具前缀都由调用方声明；超时与输出预算由框架按 server 配置统一换算。
            candidate = sessionFactory.openSession(server, null, McpSessionType.REUSE,
                    McpToolNaming.buildPrefix(server.name()));
            PooledSession ready = new PooledSession(server, candidate,
                    HostMcpToolSessionBinder.wrap(model, List.copyOf(candidate.tools())));
            PooledSession previous = sessions.put(id, ready);
            failures.remove(id);
            authorizationRequired.remove(id);
            closeQuietly(previous);
            log.info("注册 MCP 连接: id={}, name={}", id, server.name());
        } catch (RuntimeException failure) {
            closeQuietly(candidate);
            remove(id);
            if (isAuthorizationFailure(failure)) {
                if (allowAuthorizationRetry && authorizationGateway.hasUsableToken(server.name())) {
                    failures.remove(id);
                    registerLocked(id, false);
                    return;
                }
                authorizationRequired.add(id);
                failures.put(id, AUTHORIZATION_HINT);
                log.warn("注册 MCP 连接需要授权: id={}, name={}", id, server.name(), failure);
                throw new McpAuthorizationRequiredException(server.name(),
                        authorizationGateway.resolveAuthorizationUrl(server.name()), failure);
            }
            failures.put(id, resolveFailureReason(failure));
            log.warn("注册 MCP 连接失败: id={}, name={}", id, server.name(), failure);
            throw new ClientException("MCP 配置已保存，但连接或工具发现失败，请检查地址、启动命令、凭据和超时设置", failure);
        }
    }

    @Override
    public void remove(Long id) {
        throwIf(id == null, "MCP 配置标识不能为空");
        lifecycle.readLock().lock();
        try {
            // 与 register 同锁：否则在途注册会把刚摘掉的连接又发布回来，留下没人管的子进程。
            synchronized (resolveRegistrationLock(id)) {
                closeQuietly(sessions.remove(id));
                failures.remove(id);
                authorizationRequired.remove(id);
            }
        } finally {
            lifecycle.readLock().unlock();
        }
    }

    @Override
    public void reconnect(Long id) {
        throwIf(id == null, "MCP 配置标识不能为空");
        lifecycle.readLock().lock();
        try {
            // 先摘再注册且同在一把锁内：registerLocked 遇到配置未变会直接返回，不摘就不会真正重建。
            synchronized (resolveRegistrationLock(id)) {
                closeQuietly(sessions.remove(id));
                registerLocked(id);
            }
        } finally {
            lifecycle.readLock().unlock();
        }
    }

    @Override
    public McpConnectionStateVO resolveState(Long id) {
        PooledSession session = sessions.get(id);
        if (session != null) {
            // 池里有对象不等于能执行：连接被判死后工具定义仍留着，此时报「已连接」会让界面与调用对不上。
            if (!session.isAvailable()) {
                return new McpConnectionStateVO(id, McpConnectionStateVO.DISCONNECTED, null, null, null);
            }
            return new McpConnectionStateVO(id, McpConnectionStateVO.CONNECTED, session.tools().size(), null);
        }
        if (authorizationRequired.contains(id)) {
            return new McpConnectionStateVO(id, McpConnectionStateVO.AUTHORIZATION_REQUIRED, null,
                    AUTHORIZATION_HINT, resolveAuthorizationUrl(id));
        }
        String failure = failures.get(id);
        if (failure != null) return new McpConnectionStateVO(id, McpConnectionStateVO.FAILED, null, failure);
        return new McpConnectionStateVO(id, McpConnectionStateVO.DISCONNECTED, null, null);
    }

    /** 在途授权地址按服务名取：引擎不认识配置 id，而服务名是两者共有的键 */
    private String resolveAuthorizationUrl(Long id) {
        return repository.findById(id)
                .map(model -> authorizationGateway.resolveAuthorizationUrl(model.getName()))
                .orElse(null);
    }

    /** 只报根因类型：SDK 外层多是通用句，而根因消息可能带地址或凭据，会直接展示给前端。 */
    private String resolveFailureReason(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        return root.getClass().getSimpleName();
    }

    /** 同一 id 的注册与移除共用一把锁，不同 id 之间互不阻塞。 */
    private Object resolveRegistrationLock(Long id) {
        return registrationLocks.computeIfAbsent(id, ignored -> new Object());
    }

    /**
     * @return 是否必须先走一次浏览器授权：oauth 模式且库里没有任何授权凭据。
     *         <p>有凭据就照常握手，哪怕令牌已过期——401 会用刷新令牌续上。</p>
     */
    private boolean needsAuthorizationFirst(Mcp model, McpConfig.MCP server) {
        return model.resolveAuth().isOauth() && !authorizationGateway.hasCredential(server.name());
    }

    @Override
    public McpToolScope openScope(@NonNull McpConfig mcpConfig) {
        if (mcpConfig.getMcp() == null || mcpConfig.getMcp().isEmpty()) return McpToolScope.EMPTY;
        List<McpSession> available = sessions.values().stream()
                .filter(session -> mcpConfig.getMcp().contains(session.server()))
                .map(session -> (McpSession) session)
                .toList();
        return McpToolScope.of(available);
    }

    @PreDestroy
    public void close() {
        closed = true;
        executorService.shutdownNow();
        try {
            if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("MCP 初始化线程池未在 5 秒内完全退出");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // 写锁排除在途注册：否则刚建好的连接会逃过这次关闭，子进程变成孤儿。
        lifecycle.writeLock().lock();
        try {
            sessions.values().forEach(this::closeQuietly);
            sessions.clear();
        } finally {
            lifecycle.writeLock().unlock();
        }
    }

    private void closeQuietly(McpSession session) {
        if (session == null) return;
        try {
            session.close();
        } catch (RuntimeException failure) {
            log.warn("关闭 MCP 连接失败: name={}", session.name(), failure);
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    /**
     * 工具定义随连接发布，避免请求阶段再次访问远端。
     *
     * <p>{@code tools} 缓存的是**带本地前缀**的定义（模型看到的名字）；{@code serverToolNames()}
     * 必须委托给真正的会话，否则这里会退化成「带前缀的名字」。</p>
     */
    private record PooledSession(McpConfig.MCP server, McpSession delegate,
                                 List<ToolDefinition<? extends ToolExecutor>> tools) implements McpSession {

        @Override
        public String name() {
            return server.name();
        }

        @Override
        public String description() {
            return server.description() == null ? "" : server.description();
        }

        @Override
        public List<String> serverToolNames() {
            return delegate.serverToolNames();
        }

        @Override
        public McpSessionType type() {
            return McpSessionType.REUSE;
        }

        @Override
        public void checkHealth() {
            delegate.checkHealth();
        }

        @Override
        public boolean isAvailable() {
            return delegate.isAvailable();
        }

        @Override
        public void close() {
            delegate.close();
        }
    }
}
