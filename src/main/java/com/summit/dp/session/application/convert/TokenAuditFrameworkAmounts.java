package com.summit.dp.session.application.convert;

import com.summit.core.audit.AuditStatus;
import com.summit.core.audit.DocumentElement;
import com.summit.core.audit.token.OtherTokens;
import com.summit.core.audit.token.TokenAuditDocument;
import com.summit.core.audit.token.tool.ToolAuditDocument;
import com.summit.core.audit.token.tool.ToolElement;
import com.summit.dp.session.domain.model.TokenAuditReconciler.SectionUsage;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 框架审计文档 → 扁平金额（只读取 + 状态折叠，不做任何口径换算）。
 *
 * <p><b>为什么单独一类</b>：{@code DocumentElement} 那条「只有 {@code SUCCESS} 才有值」的折叠规则
 * 以前散在视图转换器里五六个方法中，每加一个分项就抄一遍。现在它只在这里出现一次，
 * 视图层拿到的 {@code null} 一律表示「框架没给出」，不必再关心框架状态机。</p>
 *
 * <p><b>本类不做算术</b>：合并分段、残差减法、占比换算都在
 * {@code TokenAuditReconciler}（Pitest 扫描区）里，这里出现的算术只有「原样搬运」。</p>
 *
 * <p><b>两种总量分开表达</b>：{@link Snapshot#estimatedTotalTokens()} 是框架自己各估算桶之和
 * （也就是框架 {@code ratioByTotal} 的分母），<b>不是</b>模型这次收到的输入总量。
 * 后者由业务侧取会话上下文总量表达，两者不同源，谁也别拿来顶替谁。</p>
 */
public final class TokenAuditFrameworkAmounts {

    private TokenAuditFrameworkAmounts() {
    }

    /**
     * 一项框架金额：token 数 + 两种占比。
     *
     * <p>{@code tokens} 为 null 表示框架没给出（元素缺失、{@code NO_DATA}、{@code FAILED}），
     * 此时两种占比也一律为 null —— 没有金额就没有占比，绝不用 0 顶。</p>
     *
     * @param tokens          该项 token 数；null = 未知
     * @param ratioByMaxRange 占上下文上限；null = 未知
     * @param ratioByTotal    占框架估算总量（构成口径）；null = 未知
     */
    public record Amount(Integer tokens, Double ratioByMaxRange, Double ratioByTotal) {

        /** 框架未给出的金额。 */
        public static final Amount UNKNOWN = new Amount(null, null, null);
    }

    /**
     * 一个工具来源分组（MCP / SKILL）的金额。
     *
     * @param kind            分组类型
     * @param tokens          组内工具总量
     * @param ratioByMaxRange 占上下文上限
     * @param ratioByTotal    占框架估算总量
     */
    public record ToolGroupAmount(String kind, int tokens, Double ratioByMaxRange, Double ratioByTotal) {
    }

    /**
     * 单个工具的金额（只有普通工具分组有工具名明细）。
     *
     * @param toolName       工具机器名
     * @param tokens         该工具总量，含参数
     * @param argumentTokens 入参 token，只读说明
     * @param outputTokens   出参 token，只读说明
     */
    public record ToolItemAmount(String toolName, int tokens, int argumentTokens, int outputTokens) {
    }

    /**
     * 工具视图：父项金额 + 来源分组 + 普通工具明细。
     *
     * @param tokens          工具总量（框架工具视图展示值）
     * @param ratioByMaxRange 占上下文上限
     * @param ratioByTotal    占框架估算总量
     * @param items           工具名明细，按框架给的名字原样保留
     * @param mcp             MCP 分组；框架没给为 null
     * @param skill           SKILL 分组；框架没给为 null
     */
    public record ToolAmount(int tokens, Double ratioByMaxRange, Double ratioByTotal,
                             List<ToolItemAmount> items, ToolGroupAmount mcp, ToolGroupAmount skill) {

        public ToolAmount {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    /**
     * 一份框架文档拆出来的全部金额。
     *
     * @param system               系统提示词
     * @param dynamicContext       每轮背景块整块
     * @param user                 用户消息（不含背景块与附件）
     * @param attachment           非文本附件
     * @param assistant            AI 消息
     * @param tool                 {@code TOOL} 分项金额（工具总量 + 两种占比）
     * @param tools                工具下钻；框架没给为 null
     * @param toolDefinition       随请求下发的工具定义
     * @param mcpToolDefinition    MCP 工具定义
     * @param memory               记忆正文（背景块内部的归因明细，不另计总量）
     * @param sections             背景块按段拆分，<b>未合并</b>的原始顺序
     * @param estimatedTotalTokens 框架估算总量 = 所有 {@code ratioByTotal} 的分母；0/未知时为 null
     * @param otherBucketPresent   框架是否给了 {@code OtherTokens}；没给时归因小节整体不渲染
     */
    public record Snapshot(Amount system, Amount dynamicContext, Amount user, Amount attachment,
                           Amount assistant, Amount tool, ToolAmount tools,
                           Amount toolDefinition, Amount mcpToolDefinition, Amount memory,
                           List<SectionUsage> sections, Integer estimatedTotalTokens,
                           boolean otherBucketPresent) {

        public Snapshot {
            sections = sections == null ? List.of() : List.copyOf(sections);
        }
    }

    /**
     * 拆一份框架文档。
     *
     * @param document 框架审计文档，可为 null（全部金额按未知处理）
     * @return 扁平金额
     */
    public static Snapshot read(TokenAuditDocument document) {
        if (document == null) {
            return unknownSnapshot();
        }
        OtherTokens other = document.otherTokens();
        List<SectionUsage> sections = new ArrayList<>();
        if (other != null && other.dynamicContextSections() != null) {
            for (DocumentElement<Integer> section : other.dynamicContextSections()) {
                if (section != null) {
                    sections.add(new SectionUsage(section.getType(), tokensOf(section)));
                }
            }
        }
        return new Snapshot(
                amountOf(document.systemTokens()),
                amountOf(other == null ? null : other.dynamicContextTokens()),
                amountOf(document.userTokens()),
                amountOf(other == null ? null : other.attachmentTokens()),
                amountOf(document.assistantTokens()),
                toolRowAmount(document.toolTokens()),
                toolAmount(document.toolTokens()),
                amountOf(other == null ? null : other.toolDefinitionTokens()),
                amountOf(other == null ? null : other.mcpToolDefinitionTokens()),
                amountOf(other == null ? null : other.memoryTokens()),
                sections,
                estimatedTotalTokens(document),
                other != null);
    }

    /** 框架估算总量，是所有 {@code ratioByTotal} 的分母；0 表示整份报告没有任何可用估算。 */
    private static Integer estimatedTotalTokens(TokenAuditDocument document) {
        int total = document.totalTokens();
        return total > 0 ? total : null;
    }

    /** {@code TOOL} 分项的金额：金额取工具总量，占比取框架工具元素的两种占比。 */
    private static Amount toolRowAmount(DocumentElement<ToolAuditDocument> element) {
        ToolAuditDocument tools = metaOf(element);
        if (tools == null) {
            return Amount.UNKNOWN;
        }
        return new Amount(tools.toolTokens(), element.getRatioByMaxRange(), element.getRatioByTotal());
    }

    private static ToolAmount toolAmount(DocumentElement<ToolAuditDocument> element) {
        ToolAuditDocument tools = metaOf(element);
        if (tools == null) {
            return null;
        }
        List<ToolItemAmount> items = new ArrayList<>();
        if (tools.tokenDetails() != null) {
            for (Map.Entry<String, ToolElement> entry : tools.tokenDetails().entrySet()) {
                ToolElement item = entry.getValue();
                if (item == null) {
                    continue;
                }
                items.add(new ToolItemAmount(entry.getKey(), item.totalTokens(),
                        item.argumentTokens(), item.outputTokens()));
            }
        }
        return new ToolAmount(tools.toolTokens(), element.getRatioByMaxRange(), element.getRatioByTotal(),
                items, groupAmount("MCP", tools.mcpDetail()), groupAmount("SKILL", tools.skillDetail()));
    }

    private static ToolGroupAmount groupAmount(String kind, DocumentElement<ToolElement> element) {
        ToolElement item = metaOf(element);
        return item == null ? null
                : new ToolGroupAmount(kind, item.totalTokens(),
                element.getRatioByMaxRange(), element.getRatioByTotal());
    }

    /** 整型分项金额：金额缺失时占比也一并当作未知，避免「没有金额却有占比」的错配。 */
    private static Amount amountOf(DocumentElement<Integer> element) {
        Integer tokens = tokensOf(element);
        if (tokens == null) {
            return Amount.UNKNOWN;
        }
        return new Amount(tokens, element.getRatioByMaxRange(), element.getRatioByTotal());
    }

    /**
     * 只认 {@code SUCCESS} 且带整型载荷的元素。
     *
     * <p>负数说明框架测量异常：按「未知」处理，既不夹成 0（造假数据），也不抛错
     * （一次脏数据不该毁掉整份快照）。</p>
     */
    private static Integer tokensOf(DocumentElement<Integer> element) {
        Integer value = metaOf(element);
        return value == null || value < 0 ? null : value;
    }

    /** 折叠状态：只有 {@code SUCCESS} 才看载荷，其余状态一律「框架没给出」。 */
    private static <T> T metaOf(DocumentElement<T> element) {
        return element != null && element.getStatus() == AuditStatus.SUCCESS ? element.getTokenMeta() : null;
    }

    private static Snapshot unknownSnapshot() {
        return new Snapshot(Amount.UNKNOWN, Amount.UNKNOWN, Amount.UNKNOWN, Amount.UNKNOWN,
                Amount.UNKNOWN, Amount.UNKNOWN, null, Amount.UNKNOWN, Amount.UNKNOWN, Amount.UNKNOWN,
                List.of(), null, false);
    }
}
