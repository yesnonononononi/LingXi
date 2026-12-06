package com.summit.dp.workflow.application.chat;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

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
 */
@Component
public class ProductDocsPrompt {

    /** 文档在安装目录下的相对位置：electron-builder 的 extraResources 把指南落到这里。 */
    static final String PACKAGED_DOCS_DIRECTORY = "resources/docs";

    /** 打包后的插件指南文件名。 */
    static final String PLUGINS_GUIDE_FILE = "plugins-guide.md";

    /** 开发态的文档真源：仓库根下的插件指南，打包时同一份内容分发到 {@link #PACKAGED_DOCS_DIRECTORY}。 */
    static final String SOURCE_GUIDE_PATH = "plugins/README.md";

    /**
     * 拿不到安装位置时的正文。
     *
     * <p>去尾换行：本段要参与 {@code String.join("\n\n", ...)}，带着自己的尾换行会多出一个空行。
     *
     * <p>公开常量是为了让提示词契约测试引用同一份文本，而不是各自复制一份字符串。
     */
    public static final String SECTION = render(null);

    /** 插件指南的绝对路径；解析不出时为 null。构造时算一次，避免每条请求都去 stat 文件系统。 */
    private final String guidePath;

    /** 非 Spring 场景（委派链路的 {@code defaults()}、单测）用：没有安装位置，走相对位置说明。 */
    public ProductDocsPrompt() {
        this(null);
    }

    @Autowired
    public ProductDocsPrompt(@Value("${lingxi.sandbox.application-directory:}") String applicationDirectory) {
        this.guidePath = resolveGuidePath(applicationDirectory);
    }

    /** 返回本段提示词正文；空串表示本次不注入。 */
    public String load() {
        return render(guidePath);
    }

    private static String render(String guidePath) {
        String location = guidePath == null
                ? "客户端安装目录下的 `" + PACKAGED_DOCS_DIRECTORY + "/" + PLUGINS_GUIDE_FILE + "`"
                : "`" + guidePath + "`";
        return """
                # 产品文档

                产品自身的文档随客户端一起分发，不在工作区里。回答「这个插件怎么写」「这个功能怎么用」
                「某个入口在哪」这类产品问题时，先读下面这份文档，不要凭印象猜，也不要先在工作区或整个磁盘里搜。

                - 文档位置：%s
                - 插件编写指南（宿主契约、manifest 字段、槽位插槽与产物门禁）就是这份 `%s`
                - 按上面的路径直接读；读不到就说明当前是没有随包文档的裁剪版本，如实告诉用户，不要编造产品行为
                - 读取被工作区权限拦下时，告诉用户换成完全访问档位再问，不要改去全盘搜索
                - 文档与实现冲突时以实现为准，并把差异一并说明给用户
                """.formatted(location, PLUGINS_GUIDE_FILE).strip();
    }

    /**
     * 定位插件指南的绝对路径。
     *
     * <p>只有两种真实布局，没有第三种：安装态由 extraResources 落在
     * {@code <安装目录>/resources/docs/}，开发态真源就是仓库根的 {@code plugins/README.md}。
     * 两处都不在才返回 null —— 那说明拿到的目录既不是安装目录也不是仓库根，
     * 此时宁可退回「安装目录下」的相对说明，也不给模型一个必然读不到的绝对路径。</p>
     */
    private static String resolveGuidePath(String applicationDirectory) {
        if (applicationDirectory == null || applicationDirectory.isBlank()) {
            return null;
        }
        Path root = Path.of(applicationDirectory).toAbsolutePath().normalize();
        Path packaged = root.resolve(PACKAGED_DOCS_DIRECTORY).resolve(PLUGINS_GUIDE_FILE);
        if (Files.isRegularFile(packaged)) {
            return packaged.toString();
        }
        Path source = root.resolve(SOURCE_GUIDE_PATH);
        return Files.isRegularFile(source) ? source.toString() : null;
    }
}
