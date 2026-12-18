package com.summit.dp.session.api.dto;

/**
 * 发送意图切换入参（{@code PUT /session/{id}/submit-mode}）。
 *
 * <p>单字段、单独一条路径：发送意图不上锁，与执行绑定的锁定语义相反，
 * 分两个接口才不会在执行绑定里开豁免分支。</p>
 *
 * @param submitMode 目标意图名（{@code AUTO} / {@code PLAN} / {@code ASK}）；空按 {@code AUTO}
 */
public record SubmitModeRequest(String submitMode) {
}
