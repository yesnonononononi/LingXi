package com.summit.lx.workflow.infrastructure.harness.agent;

import com.summit.core.agent.Execution;
import com.summit.core.conf.McpConfig;
import com.summit.core.conf.ModelConfig;
import com.summit.core.conf.SensitiveDataProvider;
import com.summit.core.mcp.ScopeMcpProvider;
import com.summit.core.model.ModelGateway;
import com.summit.core.runtime.RuntimeFactory;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.core.workspace.WorkspaceResolver;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.runtime.agent.ChatAgent;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

@Component
public class SubAgent extends ChatAgent {

    /** 执行实例登记表：子代理执行同样会被窗口档位变更刷新。 */
    private final SessionExecutionRegistry executionRegistry;

    /**
     * RuntimeFactory 惰性注入：defaultRuntimeFactory 依赖工具注册表，而注册表里的委派工具又依赖 SubAgent，
     * 直接注入会构成循环依赖。惰性代理把解析推迟到真正执行子 Agent 时，此时运行时已就绪。
     */
    public SubAgent(@Lazy RuntimeFactory defaultRuntimeFactory,
                    ModelGateway modelGateway,
                    WorkspaceResolver workspaceResolver,
                    ScopeMcpProvider scopeMcpProvider,
                    ExecutionRepository executionRepository,
                    ExecutionControl executionControl,
                    SensitiveDataProvider<McpConfig> mcpConfigSensitiveDataProvider,
                    SensitiveDataProvider<ModelConfig> modelConfigSensitiveDataProvider,
                    SessionExecutionRegistry executionRegistry) {
        super(defaultRuntimeFactory, modelGateway, workspaceResolver, scopeMcpProvider, executionRepository,
                executionControl, mcpConfigSensitiveDataProvider, modelConfigSensitiveDataProvider);
        this.executionRegistry = executionRegistry;
    }

    @Override
    public Execution execute(Execution execution) {
        executionRegistry.bindActiveExecution(execution);
        try {
            return super.execute(execution);
        } finally {
            executionRegistry.unbindActiveExecution(execution);
        }
    }

    @Override
    public String id() {
        return "";
    }
}
