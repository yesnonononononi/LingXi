package com.summit.dp.turn.domain.model;

/**
 * 受理一瞬间的事实快照：本轮用的是哪个模型、以什么模式发出、在哪个目标下执行。
 *
 * <p><b>为什么收成一个快照而不是给 accept 加参数</b>：这些字段都是「受理那一刻确定、
 * 之后不再变」的同类事实，散成一个个形参会让受理签名一路膨胀（模型名、提供方、思考档、
 * 提交模式、目标……），每加一个事实就要改全部调用点。收成快照之后，新增事实只动这一个
 * 记录与它的写入点。</p>
 *
 * @param model      模型快照（模型名 / 提供方 / 思考档）
 * @param submitMode 发送意图；{@code null} 按普通提问处理
 * @param goalId     本轮受理时生效的会话目标 ID；{@code null} = 本轮没有目标
 */
public record TurnAcceptSnapshot(TurnModelSnapshot model, SubmitMode submitMode, Long goalId) {

    public TurnAcceptSnapshot {
        model = model == null ? TurnModelSnapshot.of(null, null, null) : model;
        submitMode = submitMode == null ? SubmitMode.AUTO : submitMode;
    }

    /** 普通提问、无目标的受理（子 Agent 委派等非用户直接发起的轮次）。 */
    public static TurnAcceptSnapshot plain(TurnModelSnapshot model) {
        return new TurnAcceptSnapshot(model, SubmitMode.AUTO, null);
    }
}
