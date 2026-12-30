package com.summit.lx.team.domain.model;

/**
 * 团队成员关联记录：成员身份（{@code agentId}）+ 它在团队里承担的责任分工。
 *
 * <p>责任是团队内的分工描述（如「交付总监」「QA 工程师」），只属于这条关联记录 ——
 * 同一个 Agent 在别的团队里责任可以完全不同，所以它不能挂到 Agent 自己身上。</p>
 *
 * @param agentId        成员 Agent 标识
 * @param responsibility 责任分工；空白视为未填，统一归一成 {@code null}
 */
public record TeamMember(Long agentId, String responsibility) {

    public TeamMember {
        responsibility = responsibility == null || responsibility.isBlank() ? null : responsibility.trim();
        if (responsibility != null && responsibility.length() > Team.MAX_RESPONSIBILITY_LENGTH) {
            throw new IllegalArgumentException("Member responsibility is too long: " + responsibility.length());
        }
    }
}
