package com.summit.dp.workflow.infrastructure.harness.agent;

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
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.runtime.agent.ChatAgent;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

@Component
@Primary
public class IChatAgent extends ChatAgent {

    /** 执行实例登记表：运行前登记、退出后摘除，窗口档位变更按它找到正在跑的执行。 */
    private final SessionExecutionRegistry executionRegistry;

    /** 两类配置必须分别注入，恢复时才能按原版本取回连接参数。 */
    public IChatAgent(RuntimeFactory defaultRuntimeFactory,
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
        return "chatAgent";
    }
}
