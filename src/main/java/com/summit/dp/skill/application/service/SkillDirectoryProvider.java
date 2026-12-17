package com.summit.dp.skill.application.service;

import java.nio.file.Path;
import java.util.List;

/** 查询与执行共用已就绪的目录清单，避免 Skill 模块反向依赖执行编排。 */
public interface SkillDirectoryProvider {
    /** 生效的 Skill 根目录，顺序即优先级（靠前的胜出）；空清单表示未启用。 */
    List<Path> roots();
}
