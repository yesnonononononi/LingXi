package com.summit.lx.workflow.infrastructure.policy;

import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.infrastructure.config.SkillProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Skill 根目录的解析与降级边界。
 *
 * <p>框架的 {@code FileSystemSkillLoader} 把「配了目录却不存在」判为错误而不是空目录，
 * 所以业务侧要么保证目录在、要么根本不传 —— 这里的每个分支都对应这两条路之一。</p>
 *
 * <p>清单顺序即优先级：用户目录在前，随包内置目录在后，所以内置技能能被用户目录里的同名项覆盖。</p>
 */
class SkillRootResolverTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("目录不存在：建出来后就绪（不能指望框架容错）")
    void missingDirectoryIsCreated() {
        Path absent = tempDir.resolve("skill");
        assertFalse(Files.exists(absent), "前置：该目录确实不存在");

        List<Path> roots = new SkillRootResolver(absent.toString()).roots();

        assertEquals(List.of(absent.toAbsolutePath().normalize()), roots);
        assertTrue(Files.isDirectory(roots.getFirst()), "必须建出来：否则框架加载器会直接抛错，每次执行都失败");
    }

    @Test
    @DisplayName("已存在的目录：原样返回，不重复创建")
    void existingDirectoryIsReused() {
        Path existing = tempDir.resolve("skill");
        assertTrue(existing.toFile().mkdirs());

        assertEquals(List.of(existing.toAbsolutePath().normalize()), new SkillRootResolver(existing.toString()).roots());
    }

    @Test
    @DisplayName("置空即关闭：不下发 Skill")
    void blankConfigDisablesSkill() {
        assertEquals(List.of(), new SkillRootResolver("").roots(), "空串是「关掉这个能力」的显式开关");
        assertEquals(List.of(), new SkillRootResolver("   ").roots(), "全空白等同于未配置");
        assertEquals(List.of(), new SkillRootResolver(null).roots());
    }

    @Test
    @DisplayName("路径被同名文件占住：降级为「无 Skill」，而不是让每次执行都抛错")
    void unusablePathDegradesInsteadOfFailingRequests() throws Exception {
        Path occupied = tempDir.resolve("skill");
        Files.writeString(occupied, "not a directory");

        assertEquals(List.of(), new SkillRootResolver(occupied.toString()).roots(),
                "建不出目录只应降级：Skill 是可选能力，不能因为它让每一次执行都在装配提示词时失败");
    }

    @Test
    @DisplayName("设置行优先于 yaml 缺省")
    void settingsRowWinsOverConfiguredDefault() {
        Path fromSettings = tempDir.resolve("from-settings");
        Path fromYaml = tempDir.resolve("from-yaml");

        SkillRootResolver resolver = new SkillRootResolver(fromYaml.toString(), null, settingsWith(fromSettings.toString()));

        assertEquals(List.of(fromSettings.toAbsolutePath().normalize()), resolver.roots());
    }

    @Test
    @DisplayName("改设置立刻生效：下一轮就用新目录，不需要重启")
    void settingsChangeTakesEffectOnNextResolution() {
        Path first = tempDir.resolve("first");
        Path second = tempDir.resolve("second");
        SettingsProvider settings = settingsWith(first.toString());

        SkillRootResolver resolver = new SkillRootResolver("", null, settings);
        assertEquals(List.of(first.toAbsolutePath().normalize()), resolver.roots());

        when(settings.current()).thenReturn(Optional.of(view(second.toString())));
        assertEquals(List.of(second.toAbsolutePath().normalize()), resolver.roots());
        assertTrue(Files.isDirectory(second), "切换后要保证新目录在，否则框架加载器直接抛错");
    }

    @Test
    @DisplayName("安装态：随包内置目录排在用户目录之后")
    void bundledDirectoryFollowsTheUserDirectory() throws Exception {
        Path user = tempDir.resolve("user-skill");
        Path installation = tempDir.resolve("LX");
        Path bundled = Files.createDirectories(installation.resolve("resources/skills"));

        List<Path> roots = new SkillRootResolver(user.toString(), installation.toString(), null).roots();

        assertEquals(List.of(user.toAbsolutePath().normalize(), bundled.toAbsolutePath().normalize()), roots,
                "用户目录必须在前：同名技能由它胜出，内置那几条才能被逐条覆盖");
    }

    @Test
    @DisplayName("开发态：真源是仓库根的 skills/，同样排在用户目录之后")
    void developmentSourceDirectoryIsUsedInsteadOfThePackagedOne() throws Exception {
        Path user = tempDir.resolve("user-skill");
        Path repository = tempDir.resolve("repo");
        Path bundled = Files.createDirectories(repository.resolve("skills"));

        assertEquals(List.of(user.toAbsolutePath().normalize(), bundled.toAbsolutePath().normalize()),
                new SkillRootResolver(user.toString(), repository.toString(), null).roots());
    }

    @Test
    @DisplayName("安装包没带那棵目录：只交出用户目录，不为它让每次执行抛错")
    void absentBundledDirectoryLeavesOnlyTheUserDirectory() throws Exception {
        Path user = tempDir.resolve("user-skill");
        Path installation = Files.createDirectories(tempDir.resolve("LX"));

        assertEquals(List.of(user.toAbsolutePath().normalize()),
                new SkillRootResolver(user.toString(), installation.toString(), null).roots());
    }

    @Test
    @DisplayName("置空即关闭：随包内置目录是内容不是开关，不随它继续生效")
    void bundledDirectoryDoesNotKeepSkillEnabledWhenTheSwitchIsOff() throws Exception {
        Path installation = tempDir.resolve("LX");
        Files.createDirectories(installation.resolve("resources/skills"));

        assertEquals(List.of(), new SkillRootResolver("", installation.toString(), null).roots());
    }

    @Test
    @DisplayName("两处指到同一棵目录：不重复列出，框架就不会把同一批技能扫两遍")
    void identicalUserAndBundledDirectoryIsListedOnce() throws Exception {
        Path installation = tempDir.resolve("LX");
        Path bundled = Files.createDirectories(installation.resolve("resources/skills"));

        assertEquals(List.of(bundled.toAbsolutePath().normalize()),
                new SkillRootResolver(bundled.toString(), installation.toString(), null).roots());
    }

    @Test
    @DisplayName("第三方技能目录存在：排在用户目录之后、随包内置之前")
    void agentsSkillsDirectoryFollowsTheUserDirectory() throws Exception {
        Path user = tempDir.resolve("user-skill");
        Path installation = tempDir.resolve("LX");
        Path bundled = Files.createDirectories(installation.resolve("resources/skills"));
        Path agents = Files.createDirectories(tempDir.resolve(".agents/skills"));

        assertEquals(List.of(user.toAbsolutePath().normalize(), agents.toAbsolutePath().normalize(),
                        bundled.toAbsolutePath().normalize()),
                new SkillRootResolver(new SkillProperties(user.toString(), agents.toString()), installation.toString(), null).roots(),
                "它也是用户级目录：同名技能可逐条覆盖内置那几条");
    }

    @Test
    @DisplayName("第三方技能目录不存在：不参与、也不替它创建")
    void absentAgentsSkillsDirectoryStaysOutAndIsNotCreated() {
        Path user = tempDir.resolve("user-skill");
        Path agents = tempDir.resolve(".agents/skills");

        assertEquals(List.of(user.toAbsolutePath().normalize()),
                new SkillRootResolver(new SkillProperties(user.toString(), agents.toString()), null, null).roots());
        assertFalse(Files.exists(agents), "那棵目录归第三方工具管，本应用不替它建");
    }

    @Test
    @DisplayName("置空即关闭：第三方目录是内容不是开关，不随它继续生效")
    void agentsDirectoryDoesNotKeepSkillEnabledWhenTheSwitchIsOff() throws Exception {
        Path agents = Files.createDirectories(tempDir.resolve(".agents/skills"));

        assertEquals(List.of(), new SkillRootResolver(new SkillProperties("", agents.toString()), null, null).roots(),
                "用户目录置空是显式开关，第三方目录跟着不生效");
    }

    @Test
    @DisplayName("第三方目录与用户目录指到同一棵：不重复列出")
    void agentsDirectoryEqualToTheUserDirectoryIsListedOnce() throws Exception {
        Path user = Files.createDirectories(tempDir.resolve("user-skill"));

        assertEquals(List.of(user.toAbsolutePath().normalize()),
                new SkillRootResolver(new SkillProperties(user.toString(), user.toString()), null, null).roots());
    }

    @Test
    @DisplayName("第三方目录运行期新建或删除：下一次解析就跟着变，不需要重启")
    void agentsDirectoryAppearingAndDisappearingTakesEffectOnTheNextResolution() throws Exception {
        Path user = tempDir.resolve("user-skill");
        Path agents = tempDir.resolve(".agents/skills");
        SkillRootResolver resolver = new SkillRootResolver(new SkillProperties(user.toString(), agents.toString()), null, null);

        assertEquals(List.of(user.toAbsolutePath().normalize()), resolver.roots());

        Files.createDirectories(agents);
        assertEquals(List.of(user.toAbsolutePath().normalize(), agents.toAbsolutePath().normalize()), resolver.roots(),
                "装完第三方工具目录才出现，不重启也该看到");

        Files.delete(agents);
        assertEquals(List.of(user.toAbsolutePath().normalize()), resolver.roots(),
                "目录被删后不能再交出去，否则框架加载器直接抛错");
    }

    @Test
    @DisplayName("全局技能清单开关关闭：第三方目录不当根，打开后下一轮就恢复")
    void globalSkillCatalogueSwitchGovernsTheAgentsDirectory() throws Exception {
        Path user = tempDir.resolve("user-skill");
        Path agents = Files.createDirectories(tempDir.resolve(".agents/skills"));
        SettingsProvider settings = settingsWith(user.toString(), false);
        SkillRootResolver resolver = new SkillRootResolver(new SkillProperties(user.toString(), agents.toString()), null, settings);

        assertEquals(List.of(user.toAbsolutePath().normalize()), resolver.roots(),
                "关掉开关就是不看那棵目录：用户自己的技能目录照常生效");

        when(settings.current()).thenReturn(Optional.of(view(user.toString(), true)));
        assertEquals(List.of(user.toAbsolutePath().normalize(), agents.toAbsolutePath().normalize()), resolver.roots(),
                "打开后不需要重启，下一轮就把第三方目录加回来");
    }

    private static SettingsProvider settingsWith(String skillDir) {
        return settingsWith(skillDir, true);
    }

    private static SettingsProvider settingsWith(String skillDir, boolean loadGlobalSkills) {
        SettingsProvider settings = mock(SettingsProvider.class);
        when(settings.current()).thenReturn(Optional.of(view(skillDir, loadGlobalSkills)));
        return settings;
    }

    private static SettingsView view(String skillDir) {
        return view(skillDir, true);
    }

    private static SettingsView view(String skillDir, boolean loadGlobalSkills) {
        return SettingsView.builder().skillDir(skillDir).loadGlobalSkills(loadGlobalSkills).teamSize(10).build();
    }
}
