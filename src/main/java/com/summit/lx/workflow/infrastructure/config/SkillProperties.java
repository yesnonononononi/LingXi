package com.summit.lx.workflow.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Skill 根目录相关的缺省配置。
 *
 * @param dir       用户技能目录的缺省值：真源在设置页（{@code user_configs.skill_dir}），置空即关闭整个 Skill 能力
 * @param agentsDir 第三方技能工具共用的目录（{@code npx skills}、{@code ego} 的挂载都在
 *                  {@code %USERPROFILE%\.agents\skills}）；存在才参与加载，置空即不追加
 */
@ConfigurationProperties("lingxi.skill")
public record SkillProperties(String dir, String agentsDir) {
}
