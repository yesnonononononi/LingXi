package com.summit.lx.workflow.application.chat;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 产品文档位置说明：告诉模型「产品自身的文档在这台机器的哪个绝对路径」。
 *
 * <p>解决的是这类翻车：用户问某个功能怎么用，模型手上没有文档，只能凭印象编；
 * 或者反过来，用户每次都得自己把文档路径贴过来才问得动。上一版只给应用内相对路径
 * {@code /docs}，而打包后它落在 {@code resources/app.asar} 内部 —— asar 不是目录，
 * 文件工具读不了，模型只能退化成全盘扫描。</p>
 *
 * <p>所以这里不给相对路径，直接把安装目录拼成绝对路径下发：安装位置由启动器经
 * {@code lingxi.sandbox.application-directory} 传入，是产品事实而不是用户可改的规范，
 * 因此单独成段，不塞进 {@code lingxi.system-prompt} —— 改偏好的人不该顺手把文档位置删掉。</p>
 *
 * <p>文档不止一篇：插件怎么写、MCP 服务怎么配，都是用户问得出口、模型不能靠猜的产品事实。
 * 只点名一份插件指南时，被问到「帮我加个 MCP 服务」的模型只能去读源码反推配置格式 ——
 * 安装版根本没有源码，于是它连判断都做不到。所以清单收在 {@link Guide} 里逐条下发：
 * 新增一篇 = 加一个枚举项 + 打包一条 extraResources，正文措辞不必再动。</p>
 */
@Component
public class ProductDocsPrompt {

    /** 文档在安装目录下的相对位置：桌面安装包将指南落到这里。 */
    static final String PACKAGED_DOCS_DIRECTORY = "resources/docs";

    /** 打包后的插件指南文件名。 */
    static final String PLUGINS_GUIDE_FILE = "plugins-guide.md";

    /** 打包后的 MCP 指南文件名。 */
    static final String MCP_GUIDE_FILE = "mcp-guide.md";

    /** 开发态的文档真源：仓库根下的插件指南，打包时同一份内容分发到 {@link #PACKAGED_DOCS_DIRECTORY}。 */
    static final String SOURCE_GUIDE_PATH = "plugins/README.md";

    /** 开发态的 MCP 指南真源，打包时复制成 {@link #MCP_GUIDE_FILE}。 */
    static final String MCP_SOURCE_GUIDE_PATH = "docs/product/mcp.md";

    /**
     * 拿不到安装位置时的正文。
     *
     * <p>去尾换行：本段要参与 {@code String.join("\n\n", ...)}，带着自己的尾换行会多出一个空行。
     *
     * <p>公开常量是为了让提示词契约测试引用同一份文本，而不是各自复制一份字符串。
     */
    public static final String SECTION = render(null);

    /** 各篇指南在本机的绝对路径，按枚举顺序排列，解析不出的那项为 null。构造时算一次，避免每条请求都去 stat 文件系统。 */
    private final List<String> guidePaths;

    /** 非 Spring 场景（委派链路的 {@code defaults()}、单测）用：没有安装位置，走相对位置说明。 */
    public ProductDocsPrompt() {
        this(null);
    }

    @Autowired
    public ProductDocsPrompt(@Value("${lingxi.sandbox.application-directory:}") String applicationDirectory) {
        this.guidePaths = resolveGuidePaths(applicationDirectory);
    }

    /** 返回本段提示词正文；空串表示本次不注入。 */
    public String load() {
        return render(guidePaths);
    }

    private static String render(List<String> guidePaths) {
        String guides = Arrays.stream(Guide.values())
                .map(guide -> "- " + guide.topic + ": " + locate(guide, guidePaths))
                .collect(Collectors.joining("\n"));
        return """
                # Product Documentation

                Product documentation ships with the client and is not inside the workspace. When answering product questions such as
                "how to write a plugin", "how to use this feature", or "where is this entry point", read the documents below first—do not guess from memory,
                and do not scan the workspace or the whole disk first.

                %s

                - Read directly from the paths above. If they cannot be read, this is a stripped build without bundled docs; tell the user honestly and do not fabricate product behavior.
                - If reading is blocked by workspace permissions, ask the user to switch to FULL_FILESYSTEM_ACCESS and ask again instead of searching the whole disk.
                - If documentation conflicts with the implementation, treat the implementation as authoritative and explain the discrepancy to the user.
                """.formatted(guides).strip();
    }

    /**
     * 一篇文档在本机的位置：解析出绝对路径就给路径，否则退回「安装目录下」的相对说明。
     *
     * <p>给一个必然读不到的绝对路径比给相对说明更糟：模型会照着读、失败，然后开始全盘搜索。
     */
    private static String locate(Guide guide, List<String> guidePaths) {
        String path = guidePaths == null ? null : guidePaths.get(guide.ordinal());
        return path == null
                ? "`" + PACKAGED_DOCS_DIRECTORY + "/" + guide.packagedFile + "` under the client installation directory"
                : "`" + path + "`";
    }

    private static List<String> resolveGuidePaths(String applicationDirectory) {
        Path root = applicationDirectory == null || applicationDirectory.isBlank()
                ? null
                : Path.of(applicationDirectory).toAbsolutePath().normalize();
        return Arrays.stream(Guide.values()).map(guide -> resolveGuidePath(root, guide)).toList();
    }

    /**
     * 定位一篇指南的绝对路径。
     *
     * <p>每篇只有两种真实布局：安装态由 extraResources 落在
     * {@code <安装目录>/resources/docs/}，开发态真源在仓库里（各篇路径见 {@link Guide}）。
     * 两处都不在就返回 null —— 那说明拿到的目录既不是安装目录也不是仓库根，
     * 此时宁可退回「安装目录下」的相对说明，也不给模型一个必然读不到的绝对路径。
     */
    private static String resolveGuidePath(Path root, Guide guide) {
        if (root == null) {
            return null;
        }
        Path packaged = root.resolve(PACKAGED_DOCS_DIRECTORY).resolve(guide.packagedFile);
        if (Files.isRegularFile(packaged)) {
            return packaged.toString();
        }
        Path source = root.resolve(guide.sourcePath);
        return Files.isRegularFile(source) ? source.toString() : null;
    }

    /** 随包产品指南清单：打包文件名、开发态真源、以及入提示词的那句主题。 */
    private enum Guide {
        PLUGINS(PLUGINS_GUIDE_FILE, SOURCE_GUIDE_PATH,
                "Plugin Authoring Guide (host contract, manifest fields, UI slots, and artifact gates)"),
        MCP(MCP_GUIDE_FILE, MCP_SOURCE_GUIDE_PATH,
                "MCP Server Configuration and Usage (config file path, record fields, transports, UI entry, and how changes take effect)");

        private final String packagedFile;
        private final String sourcePath;
        private final String topic;

        Guide(String packagedFile, String sourcePath, String topic) {
            this.packagedFile = packagedFile;
            this.sourcePath = sourcePath;
            this.topic = topic;
        }
    }
}
