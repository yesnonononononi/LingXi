package com.summit.dp.shared.vo;

/**
 * 侧栏会话的创建结果。
 *
 * <p>比普通会话多带一项继承信息：来源会话正在跑时，侧栏继承的是它内存里最新的**轮末**上下文，
 * 界面据此可以说明「这份背景是第几轮的样子」。来源未在运行（或继承内容被配对判据整段丢掉）时
 * {@code inheritRound} 为 {@code null}，界面不给提示。</p>
 *
 * @param session      新建的侧栏会话
 * @param inheritRound 继承自来源会话进行中的第几轮；无活跃来源时为 {@code null}
 */
public record SideChatVO(SessionVO session, Integer inheritRound) {
}
