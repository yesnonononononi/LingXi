package com.summit.dp.session.application.convert;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.summit.core.audit.token.TokenAuditDocument;
import com.summit.dp.session.application.convert.TokenAuditFrameworkAmounts.Amount;
import com.summit.dp.session.application.convert.TokenAuditFrameworkAmounts.Snapshot;
import com.summit.dp.session.application.convert.TokenAuditFrameworkAmounts.ToolAmount;
import com.summit.dp.session.application.convert.TokenAuditFrameworkAmounts.ToolGroupAmount;
import com.summit.dp.session.application.convert.TokenAuditFrameworkAmounts.ToolItemAmount;
import com.summit.dp.session.domain.model.TokenAuditReconciler;
import com.summit.dp.session.domain.model.TokenAuditReconciler.SectionUsage;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.*;

import java.util.ArrayList;
import java.util.List;

/**
 * 框架审计快照 → {@link SessionTokenAuditVO}（纯粹的装载与拼装）。
 *
 * <p><b>三层分工</b>：{@link TokenAuditFrameworkAmounts} 负责读框架文档并折叠审计状态；
 * {@link TokenAuditReconciler} 负责口径（分段合并、残差减法、总量换算，属 Pitest 扫描区）；
 * 本类只按契约把两者摆进 VO，<b>不做任何算术</b> —— 这里一旦出现减法，就落进了质量门禁扫不到的角落。</p>
 *
 * <p><b>{@code ratioByTotal} 的分母是框架估算总量</b>（{@link Snapshot#estimatedTotalTokens()}），
 * 不是会话实时总量：前者能保证各行百分比之和回到 100%，后者含框架没分桶的请求框架，两者不可互换。
 * 分母随 VO 一起下发，前端才可能把「占构成」的底数写出来，而不是让用户自己猜。</p>
 */
public final class TokenAuditFrameworkViewConverter {
    // 独立映射器避免业务全局数值序列化配置改写框架载荷。
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private TokenAuditFrameworkViewConverter() {
    }

    public static String write(TokenAuditDocument document) {
        if (document == null) return null;
        try {
            return MAPPER.writeValueAsString(document);
        } catch (JsonProcessingException exception) {
            throw new ClientException("框架 token 审计数据保存失败");
        }
    }

    public static SessionTokenAuditVO read(String json) {
        if (json == null) return SessionTokenAuditVO.builder().messages(List.of()).build();
        try {
            return toView(MAPPER.readValue(json, TokenAuditDocument.class));
        } catch (JsonProcessingException exception) {
            throw new ClientException("框架 token 审计数据读取失败");
        }
    }

    public static SessionTokenAuditVO toView(TokenAuditDocument document) {
        Snapshot snapshot = TokenAuditFrameworkAmounts.read(document);
        List<SectionUsage> sections = TokenAuditReconciler.mergeSections(snapshot.sections());
        return SessionTokenAuditVO.builder()
                .messages(messages(snapshot))
                .tools(toolView(snapshot.tools()))
                .requestOverhead(requestOverhead(snapshot))
                .contextAttribution(attribution(snapshot, sections))
                .estimatedTotalTokens(snapshot.estimatedTotalTokens())
                .build();
    }

    /**
     * 消息构成各行：金额未知的分项整行不渲染（{@code null} 是「框架没测到」，不是 0）。
     *
     * <p>{@code DYNAMIC_CONTEXT} 必须是独立一行：框架已把它从 userTokens 摘出单列，
     * 它既不是系统提示词也不是用户原话，混进任何一边都会让构成合计与快照总量对不上。</p>
     */
    private static List<TokenAuditCategoryVO> messages(Snapshot snapshot) {
        List<TokenAuditCategoryVO> messages = new ArrayList<>(6);
        addMessage(messages, "SYSTEM", snapshot.system(), false);
        addMessage(messages, "DYNAMIC_CONTEXT", snapshot.dynamicContext(), false);
        addMessage(messages, "USER", snapshot.user(), false);
        addMessage(messages, "ATTACHMENT", snapshot.attachment(), false);
        addMessage(messages, "AI", snapshot.assistant(), false);
        addMessage(messages, "TOOL", snapshot.tool(), true);
        return messages;
    }

    private static void addMessage(List<TokenAuditCategoryVO> messages, String type, Amount amount,
                                   boolean expandable) {
        if (amount.tokens() == null) return;
        messages.add(TokenAuditCategoryVO.builder().type(type).tokens(amount.tokens())
                .ratio(amount.ratioByMaxRange()).ratioByTotal(amount.ratioByTotal())
                .expandable(expandable).build());
    }

    private static TokenAuditToolBreakdownVO toolView(ToolAmount tools) {
        if (tools == null) return null;
        List<TokenAuditToolItemVO> items = new ArrayList<>(tools.items().size());
        for (ToolItemAmount item : tools.items()) {
            items.add(TokenAuditToolItemVO.builder().toolName(item.toolName()).tokens(item.tokens())
                    .argumentTokens(item.argumentTokens()).outputTokens(item.outputTokens()).build());
        }
        // 普通工具只有逐工具计数，没有组总量和比例，不能以求和或减法补齐。
        TokenAuditOrdinaryToolsVO ordinary = items.isEmpty() ? null : new TokenAuditOrdinaryToolsVO(items);
        return TokenAuditToolBreakdownVO.builder().tokens(tools.tokens())
                .ratio(tools.ratioByMaxRange()).ratioByTotal(tools.ratioByTotal())
                .ordinary(ordinary).mcp(groupView(tools.mcp())).skill(groupView(tools.skill())).build();
    }

    private static TokenAuditToolGroupVO groupView(ToolGroupAmount group) {
        return group == null ? null : TokenAuditToolGroupVO.builder().groupKind(group.kind())
                .tokens(group.tokens()).ratio(group.ratioByMaxRange())
                .ratioByTotal(group.ratioByTotal()).build();
    }

    /**
     * 请求开销小节：框架给的只有两项工具定义，父项金额与残差是业务口径，由查询期补。
     *
     * <p>两项都没有金额时整块不给 —— 一个没有子项的父项无法闭合，只会误导。</p>
     */
    private static TokenAuditRequestOverheadVO requestOverhead(Snapshot snapshot) {
        TokenAuditOverheadItemVO definition = overheadItem(snapshot.toolDefinition());
        TokenAuditOverheadItemVO mcpDefinition = overheadItem(snapshot.mcpToolDefinition());
        if (definition == null && mcpDefinition == null) {
            return null;
        }
        return TokenAuditRequestOverheadVO.builder()
                .itemCount((definition == null ? 0 : 1) + (mcpDefinition == null ? 0 : 1))
                .toolDefinition(definition).mcpToolDefinition(mcpDefinition).build();
    }

    private static TokenAuditOverheadItemVO overheadItem(Amount amount) {
        return amount.tokens() == null ? null : TokenAuditOverheadItemVO.builder()
                .tokens(amount.tokens()).ratio(amount.ratioByMaxRange())
                .ratioByTotal(amount.ratioByTotal()).build();
    }

    /**
     * 动态上下文归因小节：按段合并后的分段 + 不属于任何一段的剩余。
     *
     * <p>框架没给 {@code OtherTokens} 时整块不给（历史快照连分项都没有）；
     * 给了但没有可用段时仍然下发，只是 {@code sections} 为空、{@code unattributedTokens} 为 null ——
     * 那表示「框架没切段」，不是「各段都是 0」。</p>
     *
     * <p>分段不提供占比：合并后的金额不对应任何单段，框架给的单段比例套上去就是错数据。</p>
     */
    private static TokenAuditContextAttributionVO attribution(Snapshot snapshot,
                                                              List<SectionUsage> sections) {
        if (!snapshot.otherBucketPresent()) {
            return null;
        }
        List<TokenAuditContextSectionVO> sectionViews = new ArrayList<>(sections.size());
        for (SectionUsage section : sections) {
            sectionViews.add(TokenAuditContextSectionVO.builder()
                    .kind(section.kind()).tokens(section.tokens()).build());
        }
        return TokenAuditContextAttributionVO.builder()
                .memoryTokens(snapshot.memory().tokens())
                .sections(sectionViews)
                .unattributedTokens(TokenAuditReconciler.unattributedTokens(
                        snapshot.dynamicContext().tokens(), sections))
                .build();
    }

    public static void applyLiveUsage(SessionTokenAuditVO view, Integer total, Integer max, Double ratio) {
        view.setLiveTotalTokens(total);
        view.setLiveMaxTokens(max);
        view.setLiveRatio(ratio);
        view.setRemainingTokens(total == null || max == null ? null : max - total);
        // 剩余比例只由框架已用比例换算，不再从计数反推。
        view.setRemainingRatio(ratio == null ? null : 1 - ratio);
    }
}
