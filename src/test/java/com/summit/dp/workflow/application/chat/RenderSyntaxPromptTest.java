package com.summit.dp.workflow.application.chat;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 渲染语法段的契约测试：这一段是前后端的共同约定，写错等于让模型照着错的写法输出。
 */
class RenderSyntaxPromptTest {

    /**
     * 示例链接必须和前端 {@code utils/localFileLink.ts} 认的形状一致：
     * 前导斜杠 + 盘符 + 行号。前端那条正则只认绝对路径，示例写错模型就会照着写错。
     */
    private static final Pattern LOCAL_FILE_LINK_EXAMPLE = Pattern.compile("\\[[^\\]]+\\]\\(/[A-Za-z]:/[^)\\s]+:\\d+\\)");

    /**
     * 本地图片示例：`![说明](/盘符/路径.png)`，不带行号。
     *
     * <p>前端 {@code utils/markdown.ts} 的 image 规则复用本地文件链接的解析，所以这里也必须是
     * 前导斜杠 + 盘符的绝对路径。</p>
     */
    private static final Pattern LOCAL_IMAGE_EXAMPLE = Pattern.compile("!\\[[^\\]]*\\]\\(/[A-Za-z]:/[^)\\s]+\\)");

    /**
     * 正面样例的权威文本：前端同名 fixture 拿它跑真实渲染，后端拿它校提示词，两边必须逐字相同。
     *
     * <p>Maven 的测试工作目录是模块根，所以直接用相对路径读。
     */
    private static final Path SAMPLE_FIXTURE = Path.of("frontend", "tests", "fixtures", "renderSyntaxSample.md");

    @Test
    void sectionTeachesEveryProductRenderSyntax() {
        String section = new RenderSyntaxPrompt().load();
        assertTrue(section.startsWith("# Product Rendering Syntax"), "段落要有独立标题，便于在整段提示词里定位");
        assertTrue(section.contains("## Local File Links"), "必须写明本地文件链接语法");
        assertTrue(section.contains("## Local Images"), "必须写明本地图片语法（渲染成可点击的图，点击打开预览面板）");
        assertTrue(section.contains("## Mermaid Diagrams"), "必须写明 Mermaid 围栏");
        assertTrue(section.contains("## HTML Page Preview"), "必须写明 HTML 页面预览语法");
        assertTrue(section.contains("## Code Blocks"), "必须写明代码块围栏");
        assertTrue(section.contains("```mermaid"), "Mermaid 必须给出可直接抄的围栏写法");
        assertTrue(section.contains("```lx-preview"), "HTML 页面预览必须给出可直接抄的围栏写法");
        assertTrue(section.contains("at that line"), "要说明点击后会发生什么，否则模型没动机去用");
    }

    /**
     * 图片段的可抄示例必须是绝对路径 Markdown 图片：写错形状，前端只会渲染成一个破图或普通外链。
     */
    @Test
    void localImageExampleMatchesTheSyntaxTheFrontendParses() {
        String section = new RenderSyntaxPrompt().load();
        assertTrue(LOCAL_IMAGE_EXAMPLE.matcher(section).find(),
                "示例必须是「![说明](/盘符/路径.png)」这种前端认得的绝对路径");
        assertTrue(section.contains("opens it in the right-side preview panel"), "要说明点击后右侧预览面板会打开这张图");
        assertTrue(section.contains("right-clicking"), "要说明右键可复制/另存为/在文件管理器中打开");
        assertTrue(section.contains("16 MB"), "体积上限必须写成硬指标，别让模型输出注定打不开的图");
        assertTrue(section.contains("png"), "必须点名支持的扩展名");
    }

    @Test
    void localFileLinkExampleMatchesTheSyntaxTheFrontendParses() {
        String section = new RenderSyntaxPrompt().load();
        assertTrue(LOCAL_FILE_LINK_EXAMPLE.matcher(section).find(),
                "示例链接必须是「/盘符/路径:行号」这种前端认得的绝对路径");
        assertTrue(section.contains("absolute paths"), "必须强调只能是绝对路径");
        assertTrue(section.contains("%20"), "路径含空格要用 %20，否则 Markdown 解析不出链接");
        assertTrue(section.contains("do not fabricate them from memory"), "必须禁止编造路径与行号");
    }

    /**
     * 失效情况必须写明：模型最常见的错法就是把链接包进反引号（以为在「举例」），
     * 渲染器只会原样输出，用户看到的是一条死的 Markdown 源码。
     */
    @Test
    void sectionNamesTheWaysAFileLinkSilentlyFails() {
        String section = new RenderSyntaxPrompt().load();
        assertTrue(section.contains("## Invalid Cases"), "要有一段说明写清哪些写法不生效");
        assertTrue(section.contains("backticks"), "包进反引号/代码块是最常见的失效原因");
        assertTrue(section.contains("demonstrates syntax"), "要说清「展示语法」与「用语法」的区别，否则模型仍会顺手加反引号");
        assertTrue(section.contains("Relative paths"), "相对路径只会变成普通外链，必须点名");
    }

    @Test
    void htmlPreviewSectionTeachesSelfContainedSingleFileContract() {
        String section = new RenderSyntaxPrompt().load();
        assertTrue(section.contains("path: /D:/x/demo.html"), "示例必须给出前端可解析的绝对路径 .html 文件");
        assertTrue(section.contains("single-file self-contained"), "必须明确要求 HTML 文件单文件自包含");
        assertTrue(section.contains("<style>") && section.contains("<script>"), "必须说明 CSS/JS 需要内联");
        assertTrue(section.contains("sandbox"), "必须说明正文预览运行在沙箱中");
    }

    @Test
    void sectionDoesNotLeakImplementationDetails() {
        String section = new RenderSyntaxPrompt().load();
        // 前端类名与属性名是实现细节，写进提示词只会诱导模型去猜 DOM。
        assertFalse(section.contains("data-local-file"), "不应把前端属性名写进提示词");
        assertFalse(section.contains("data-html-preview"), "不应把 HTML 预览占位属性写进提示词");
        assertFalse(section.contains("lx-local-file"), "不应把前端类名写进提示词");
        assertFalse(section.contains("lx-local-image"), "不应把图片框类名写进提示词");
        assertFalse(section.contains("file-preview:"), "不应把 IPC 通道名写进提示词");
    }

    /**
     * 公式样例里的 LaTeX 命令须以单反斜杠形态出现在提示词正文中：源文件里的反斜杠本身要转义成双写，
     * 多写一层，模型看到的就是 {@code \\log}，照抄出去渲染不出公式。
     */
    @Test
    void mathSampleKeepsSingleBackslashInRenderedText() {
        String section = new RenderSyntaxPrompt().load();
        assertTrue(section.contains("$O(n \\log n)$"), "行内公式样例要原样保留 LaTeX 命令的单反斜杠");
        assertTrue(section.contains("\\mathrm{Softmax}(z_i) = \\frac{e^{z_i}}{\\sum_{j=1}^{K} e^{z_j}}"),
                "块级公式样例要原样保留 LaTeX 命令的单反斜杠");
    }

    /**
     * 正面样例与前端 fixture 必须逐字相同：一份给模型看，一份给渲染器跑，靠这个断言互锁。
     *
     * <p>一旦只改单边（只改提示词文案、或只改 fixture），「前端能渲染」与「模型看到」就会错位，
     * 这正是原来那段提示词出问题的根源：示例从没被真实解析器验证过。
     */
    @Test
    void sampleIsTheSameTextTheFrontendRenders() throws IOException {
        String fixture = Files.readString(SAMPLE_FIXTURE).replace("\r\n", "\n").trim();
        assertTrue(fixture.contains("](") && fixture.contains("!["), "样例 fixture 必须同时给出文件链接与图片");
        assertTrue(new RenderSyntaxPrompt().load().contains(fixture), "「正确样例」必须与前端 fixture 逐字相同");
    }

    /**
     * 正面样例必须裸写：包进反引号就等于示范错形态，模型会照抄，正文就变成死源码。
     *
     * <p>只看「失效情况」之前的部分——那一节本来就是用来展示错误写法的围栏。
     */
    @Test
    void sampleIsNakedInsteadOfBacktickWrapped() {
        String section = new RenderSyntaxPrompt().load();
        int failureSection = section.indexOf("## Invalid Cases");
        assertTrue(failureSection > 0, "失效情况必须单独成节，且排在正确样例之后");
        String positive = section.substring(0, failureSection);
        assertFalse(positive.matches("(?s).*`!?\\[.*"), "正确样例里的链接/图片不得包进反引号：模型会照抄");
    }
}
