package com.summit.lx.workflow.infrastructure.policy;

import com.summit.lx.skill.application.service.SkillDirectoryProvider;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.infrastructure.config.SkillProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Skill 根目录的解析与就绪：用户目录排在前面（设置页 {@code skillDir} 优先，yaml 项 {@code lingxi.skill.dir}
 * 只作缺省），随后是第三方技能目录 {@code ~/.agents/skills}，最后是随包内置目录；清单顺序即优先级 ——
 * 同名技能由靠前的根胜出，内置技能因此能被用户目录或第三方目录里的同名项逐条覆盖，而不必整份改造。
 *
 * <p><b>为什么必须把用户目录建出来，而不是「不存在就不传」</b>：框架的 {@code FileSystemSkillLoader}
 * 把「配了目录却不存在」判为错误，而不是空目录（见框架用例
 * {@code invalidConfiguredDirectoryIsAnErrorRatherThanAnEmptyCatalog}）。所以业务侧只有两条路——
 * 要么根本不传 skillConfig，要么保证目录在。解析时建一次，让「传出去」这条路始终成立。</p>
 *
 * <p><b>第三方技能目录只判存在、不创建</b>：它归 {@code npx skills} / {@code ego} 这类工具管，
 * 本应用往里建空目录是越界；没装过就完全不参与，既不报错也不留空壳。</p>
 *
 * <p><b>随包内置目录只判存在、不去创建</b>：它落在安装目录里（装到 Program Files 时不可写），
 * 而且它的内容归发版产物管。安装包没带这棵目录（早期版本或裁剪版）就只交出用户目录，
 * 不因它让每次请求都抛错。</p>
 *
 * <p>目录不可用时降级为「本次运行不提供 Skill」：Skill 是可选能力，不能因为一个目录建不出来，
 * 就让每一次执行都在装配系统提示词时抛错。</p>
 *
 * <p><b>第三方目录受设置页开关管控</b>：设置页「自动加载全局技能清单」关掉后，第三方目录不进根清单，
 * 连存在性都不去看；用户自己的目录与随包内置目录照常工作。</p>
 *
 * <p><b>每次调用都重解析</b>：设置页改目录或拧开关后要立刻生效（无需重启），因此 {@link #roots()} 每次
 * 比对输入（用户目录 + 第三方目录是否参与且当前是否存在），变了才重建 —— 既不会每轮请求都去建目录/刷日志，
 * 也不会用到陈旧结果。</p>
 */
@Slf4j
@Component
public class SkillRootResolver implements SkillDirectoryProvider {

    /** 随包内置技能目录在安装目录下的相对位置：桌面安装包将仓库 skills/ 落到这里。 */
    static final String PACKAGED_SKILLS_DIRECTORY = "resources/skills";

    /** 随包内置技能目录的开发态真源：仓库根的 skills/，打包时同一份内容分发到 {@link #PACKAGED_SKILLS_DIRECTORY}。 */
    static final String SOURCE_SKILLS_DIRECTORY = "skills";

    /** 配置来源：yaml 缺省目录与第三方技能目录。 */
    private final SkillProperties properties;

    /** 设置来源；null 表示无设置（显式目录模式，或未被 Spring 装配的测试）。 */
    private final SettingsProvider settingsProvider;

    /** 随包内置技能目录；{@code null} 表示这台机器上没这棵目录（拿不到安装位置，或安装包没带）。 */
    private final Path builtinRoot;

    /** 第三方技能目录的绝对路径，构造时解析一次；{@code null} 表示配置为空或非法（非法只告警一次）。 */
    private final Path configuredAgentsRoot;

    /** 上一次解析结果；整份快照一次发布，读侧不会看到「新键配旧清单」。 */
    private volatile Snapshot applied;

    /** 显式指定目录：测试与「本次运行固定用一个目录」的场景，不读设置行，也没有随包内置与第三方目录。 */
    public SkillRootResolver(String configuredDir) {
        this(new SkillProperties(configuredDir, null), null, null);
    }

    /** 显式指定目录与安装位置：不读设置行。 */
    public SkillRootResolver(String configuredDir, String applicationDirectory, SettingsProvider settingsProvider) {
        this(new SkillProperties(configuredDir, null), applicationDirectory, settingsProvider);
    }

    @Autowired
    public SkillRootResolver(SkillProperties properties,
                             @Value("${lingxi.sandbox.application-directory:}") String applicationDirectory,
                             SettingsProvider settingsProvider) {
        this.properties = properties;
        this.settingsProvider = settingsProvider;
        this.builtinRoot = resolveBuiltinRoot(applicationDirectory);
        this.configuredAgentsRoot = parseConfiguredPath(properties == null ? null : properties.agentsDir());
    }

    /** Skill 根目录清单；空清单表示未启用。调用方据此决定是否下发 skillConfig 与 read_skill。 */
    @Override
    public List<Path> roots() {
        String configured = currentConfiguredDir();
        // 用户目录置空即整体关闭，此时第三方目录不参与；开关关掉时同理，连存在性都不必看。
        Path agents = configured.isEmpty() || !globalSkillsLoadEnabled() ? null : existingDirectory(configuredAgentsRoot);
        Snapshot current = this.applied;
        if (current != null && current.sameInputs(configured, agents)) {
            return current.roots();
        }
        return rebuild(configured, agents);
    }

    /** 并发下只让一个线程重建；等锁期间别人已经发布同一份输入，就直接复用。 */
    private synchronized List<Path> rebuild(String configured, Path agents) {
        Snapshot current = this.applied;
        if (current != null && current.sameInputs(configured, agents)) {
            return current.roots();
        }
        Snapshot next = prepare(configured, agents);
        // 快照整体替换：只发「输入」而晚一步发「清单」，并发调用会读到新输入配旧清单。
        this.applied = next;
        return next.roots();
    }

    /**
     * 一次解析的完整结果。
     *
     * @param configured 生效的用户技能目录（空串表示未启用）
     * @param agentsRoot 参与本次解析的第三方目录；开关关闭或目录不存在时为 {@code null}
     * @param roots      解析出的根目录清单，顺序即优先级；空清单表示本次运行不加载 Skill
     */
    private record Snapshot(String configured, Path agentsRoot, List<Path> roots) {

        boolean sameInputs(String configured, Path agentsRoot) {
            return this.configured.equals(configured) && Objects.equals(this.agentsRoot, agentsRoot);
        }
    }

    /** 生效的配置串：设置行的 skillDir 优先，未配置才回落到 yaml 缺省。空串统一成 ""。 */
    private String currentConfiguredDir() {
        if (settingsProvider != null) {
            String configured = settingsProvider.current()
                    .map(SettingsView::skillDir)
                    .orElse(null);
            if (configured != null) {
                return configured.trim();
            }
        }
        String fallback = properties == null ? null : properties.dir();
        return fallback == null ? "" : fallback.trim();
    }

    /** 生效的全局技能清单开关：设置页开关优先，缺省开启（与引入该开关前的行为一致）。 */
    private boolean globalSkillsLoadEnabled() {
        if (settingsProvider == null) {
            return true;
        }
        return settingsProvider.current().map(SettingsView::loadGlobalSkills).orElse(true);
    }

    private Snapshot prepare(String configured, Path agents) {
        // 置空即关闭：给部署方一个不改代码就能摘掉该能力的开关，随包内置与第三方目录也跟着不生效。
        if (configured == null || configured.isBlank()) {
            log.info("未配置 Skill 根目录，本次运行不加载 Skill");
            return new Snapshot("", null, List.of());
        }
        Path userRoot;
        try {
            userRoot = Path.of(configured).toAbsolutePath().normalize();
            Files.createDirectories(userRoot);
            log.info("Skill 根目录已就绪: path={}", userRoot);
        } catch (InvalidPathException | IOException e) {
            log.error("Skill 根目录不可用，本次运行不加载 Skill: path={}", configured, e);
            return new Snapshot(configured, agents, List.of());
        }
        // 用户目录排前：同名技能先命中用户的，所以内置那几条能被逐条覆盖。
        // 两处指到同一棵目录时不重复列，否则框架会把同一批技能扫两遍。
        List<Path> roots = new ArrayList<>();
        addDistinct(roots, userRoot);
        addDistinct(roots, agents);
        addDistinct(roots, builtinRoot);
        return new Snapshot(configured, agents, List.copyOf(roots));
    }

    /** 目录存在才交出去：第三方目录归 {@code npx skills} / {@code ego} 这类工具管，没装过就完全不参与。 */
    private static Path existingDirectory(Path candidate) {
        return candidate != null && Files.isDirectory(candidate) ? candidate : null;
    }

    /** 解析配置里的第三方目录：非法路径只在这里告警一次（配置在进程运行期不变），调用侧只判存在性。 */
    private static Path parseConfiguredPath(String configured) {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        try {
            return Path.of(configured.trim()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            log.warn("第三方 Skill 目录配置不可用，已跳过: path={}", configured, e);
            return null;
        }
    }

    private static void addDistinct(List<Path> roots, Path candidate) {
        if (candidate != null && !roots.contains(candidate)) {
            roots.add(candidate);
        }
    }

    /** 定位随包内置技能目录：安装态在 {@code <安装目录>/resources/skills}，开发态真源在仓库根的 skills/。 */
    private static Path resolveBuiltinRoot(String applicationDirectory) {
        if (applicationDirectory == null || applicationDirectory.isBlank()) {
            return null;
        }
        Path root = Path.of(applicationDirectory).toAbsolutePath().normalize();
        Path packaged = root.resolve(PACKAGED_SKILLS_DIRECTORY);
        if (Files.isDirectory(packaged)) {
            return packaged;
        }
        Path source = root.resolve(SOURCE_SKILLS_DIRECTORY);
        return Files.isDirectory(source) ? source : null;
    }
}
