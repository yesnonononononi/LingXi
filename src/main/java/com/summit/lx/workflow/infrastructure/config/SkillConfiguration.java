package com.summit.lx.workflow.infrastructure.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 启用 Skill 根目录配置绑定。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SkillProperties.class)
public class SkillConfiguration {
}
