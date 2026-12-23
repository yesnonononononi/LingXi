package com.summit.dp.skill.application.service;

import com.summit.core.conf.SkillConfig;
import com.summit.core.skill.SkillLoader;
import com.summit.core.skill.SkillResume;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.skill.application.vo.SkillDetailVO;
import com.summit.dp.skill.application.vo.SkillVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Skill 查询：清单给输入区自动补全与设置页「技能」页签，详情给该页签的详情面板。
 *
 * <p>直接复用框架已装配的 {@link SkillLoader}（本地环境即 {@code FileSystemSkillLoader}），
 * 与执行侧同一条解析链路，目录里新增 SKILL.md 无需重启即可见。</p>
 */
@Service
@RequiredArgsConstructor
public class SkillQueryService {

    private final SkillLoader skillLoader;
    private final SkillDirectoryProvider skillDirectoryProvider;

    /**
     * 列出当前生效的全部 Skill。
     *
     * <p>Skill 能力关闭（根目录未配置或不可用）时返回空清单而不是报错：
     * Skill 是可选能力，前端据此隐藏入口，不能因为一个开关让面板 500。</p>
     */
    public List<SkillVO> listSkills() {
        return resumes().stream()
                .map(skill -> new SkillVO(skill.name(), skill.description()))
                .toList();
    }

    /**
     * 单个 Skill 的详情与正文。
     *
     * <p>名字只在框架解析出的清单里定位，要读的文件也取自框架给的入口路径 ——
     * 不接受调用方传入路径，所以「读到技能根之外」这条路不存在。</p>
     *
     * @throws ClientException 清单里没有该名字，或对应的 SKILL.md 已读不出来（如刚被删）
     */
    public SkillDetailVO skillDetail(String name) {
        return resumes().stream()
                .filter(skill -> skill.name().equals(name))
                .findFirst()
                .map(this::detailOf)
                .orElseThrow(() -> new ClientException("技能不存在或已被移除：" + name));
    }

    /** 当前是否启用了 Skill 能力（根目录非空）。配置页与 Agent 预置技能校验都按这一个判据说话。 */
    public boolean enabled() {
        return !skillDirectoryProvider.roots().isEmpty();
    }

    /** 当前生效的 Skill 解析结果；根目录为空即「本次运行不加载 Skill」。 */
    private List<SkillResume> resumes() {
        List<Path> roots = skillDirectoryProvider.roots();
        if (roots.isEmpty()) {
            return List.of();
        }
        return skillLoader.load(new SkillConfig(roots));
    }

    /** 详情才读正文：清单不背这份开销，点开哪个读哪个。 */
    private SkillDetailVO detailOf(SkillResume skill) {
        try {
            String content = Files.readString(Path.of(skill.path()));
            return new SkillDetailVO(skill.name(), skill.description(), skill.path(), content);
        } catch (IOException e) {
            throw new ClientException("读取技能文件失败：" + skill.path(), e);
        }
    }
}
