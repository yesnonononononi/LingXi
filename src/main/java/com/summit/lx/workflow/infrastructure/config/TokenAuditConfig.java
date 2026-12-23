package com.summit.lx.workflow.infrastructure.config;

import com.summit.core.audit.TokenAuditor;
import com.summit.core.compact.Tokenizer;
import com.summit.core.tool.ToolRegistry;
import com.summit.runtime.audit.DefaultTokenAuditor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * token 审计的接线。
 *
 * <p><b>不再注入 MCP 定义</b>：未声明的工具（远端 MCP 与按需披露的本地工具）从不单独进入模型工具表，
 * 一律经 {@code call_tool} 网关转发。
 * 因此模型为工具定义付的 token 就是「静态工具 + 网关」这一份，{@code DefaultTokenAuditor} 自己按
 * 注册表与请求名单算得出来，MCP 定义那一桶恒为零；外部再喂一份定义清单只会得到重复计数。</p>
 *
 * <p>远端工具的 schema 计在工具调用结果里（检索返回值），不属于定义桶——这也是查一条就付一次的原因。</p>
 *
 * <p>审计的分母取自执行的 {@code Execution.contextWindow()}，不由审计器持有 ——
 * 上下文窗口是每次请求的规格，审计要按当时生效的窗口算占比。</p>
 */
@Configuration(proxyBeanMethods = false)
public class TokenAuditConfig {
    @Bean
    @ConditionalOnMissingBean(TokenAuditor.class)
    public TokenAuditor tokenAuditor(Tokenizer tokenizer, ToolRegistry toolRegistry) {
        return new DefaultTokenAuditor(tokenizer, toolRegistry);
    }
}
