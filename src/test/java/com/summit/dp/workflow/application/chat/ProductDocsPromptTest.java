package com.summit.dp.workflow.application.chat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 产品文档段的契约测试。
 *
 * <p>这一段解决的具体问题：用户问「这个功能怎么用」时，模型手上没有文档只能靠印象编，
 * 或者反过来得让用户每次手动贴文档路径。上一版只给应用内的 {@code /docs} 相对路径，
 * 打包后它落在 {@code app.asar} 内部 —— 文件工具读不了，模型于是全盘扫描找文档。</p>
 *
 * <p>所以本段的核心契约不是「写了 /docs」，而是「给出了这台机器上能直接读的绝对路径」。
 */
class ProductDocsPromptTest {

    /** 安装目录里指南的实际位置，与 electron-builder 的 extraResources 目标一致。 */
    private static Path installGuide(Path installRoot) throws IOException {
        Path guide = installRoot.resolve("resources/docs/plugins-guide.md");
        Files.createDirectories(guide.getParent());
        Files.writeString(guide, "# 插件编写指南\n");
        return guide;
    }

    @Test
    void sectionNamesTheConcreteDocsLocation() {
        String section = new ProductDocsPrompt().load();
        assertTrue(section.startsWith("# 产品文档"), "段落要有独立标题，便于在整段提示词里定位");
        assertTrue(section.contains(ProductDocsPrompt.PLUGINS_GUIDE_FILE), "必须点名插件指南文件名，模型才知道该读哪份");
    }

    /**
     * 打包后的真实形态：安装目录 + extraResources 落点。
     *
     * <p>这条是本次修复的正题 —— 缺了绝对路径，模型只能靠猜目录名或全盘搜索。</p>
     */
    @Test
    void sectionCarriesTheAbsoluteGuidePathOfTheInstalledApplication(@TempDir Path installRoot) throws IOException {
        Path guide = installGuide(installRoot);

        String section = new ProductDocsPrompt(installRoot.toString()).load();

        assertTrue(section.contains(guide.toString()), "必须直接给出安装目录下的指南绝对路径，而不是相对路径：" + section);
        assertFalse(section.contains("`/docs`"), "不许再退回应用内相对路径，它在打包态读不到");
    }

    /** 开发态：安装位置是仓库根，指南真源在 plugins/README.md。 */
    @Test
    void sectionFallsBackToTheSourceGuideInADevelopmentCheckout(@TempDir Path checkout) throws IOException {
        Path source = checkout.resolve(ProductDocsPrompt.SOURCE_GUIDE_PATH);
        Files.createDirectories(source.getParent());
        Files.writeString(source, "# 插件编写指南（前端）\n");

        String section = new ProductDocsPrompt(checkout.toString()).load();

        assertTrue(section.contains(source.toString()), "开发态要指向仓库里的指南真源：" + section);
    }

    /**
     * 两处都不存在时不许编造绝对路径。
     *
     * <p>给一个必然读不到的绝对路径比给相对说明更糟：模型会照着读、失败，然后开始全盘搜索。</p>
     */
    @Test
    void sectionDoesNotInventAnAbsolutePathWhenNoGuideExists(@TempDir Path emptyDirectory) {
        String section = new ProductDocsPrompt(emptyDirectory.toString()).load();

        assertTrue(section.contains("安装目录"), "找不到文档时退回「安装目录下」的相对说明：" + section);
        assertFalse(section.contains(emptyDirectory.toString()), "不许把不存在的路径写成事实：" + section);
    }

    /** 拿不到安装位置（非 Spring 场景、字段缺失）时不能抛异常，也不能吐出半截正文。 */
    @Test
    void sectionStaysUsableWithoutAnApplicationDirectory() {
        String section = new ProductDocsPrompt("  ").load();
        assertTrue(section.startsWith("# 产品文档"), section);
        assertTrue(section.contains(ProductDocsPrompt.PACKAGED_DOCS_DIRECTORY), "必须说明文档在安装目录的哪个子目录：" + section);
    }

    /** 「先读文档」是本段存在的理由，写成软建议就等于没写。 */
    @Test
    void sectionTellsTheModelToReadDocsBeforeAnswering() {
        String section = new ProductDocsPrompt().load();
        assertTrue(section.contains("先读"), "必须要求先读文档再回答产品问题");
        assertTrue(section.contains("不要凭印象猜"), "必须明确禁止凭印象编造产品行为");
    }

    /** 模型全盘 findstr 找文档既慢又常撞空，本段必须把这条堵死。 */
    @Test
    void sectionForbidsScanningTheDiskWhenThePathIsGiven() {
        String section = new ProductDocsPrompt().load();
        assertTrue(section.contains("不要先在工作区或整个磁盘里搜"), "必须明确禁止全盘扫描：" + section);
    }

    /** 缺文档时编造比说不知道更糟：客户端版本可能确实没带这份文档。 */
    @Test
    void sectionTellsTheTruthWhenDocsAreMissing() {
        String section = new ProductDocsPrompt().load();
        assertTrue(section.contains("如实告诉用户"), "缺文档时必须如实说明，不许编");
        assertTrue(section.contains("以实现为准"), "文档与实现冲突时要以实现为准，否则会照着过期文档误导用户");
    }

    /**
     * 默认档位（APPROVAL_REQUIRED）下文件工具只让读工作区内，安装目录在工作区外会被直接拒读。
     *
     * <p>没有这条退路，模型唯一的出路就是回头全盘搜索 —— 正好是本次要消灭的行为。</p>
     */
    @Test
    void sectionPointsAtThePermissionEscapeHatchWhenTheReadIsBlocked() {
        String section = new ProductDocsPrompt().load();
        assertTrue(section.contains("完全访问"), "被工作区权限拦住时，要告诉用户切到完全访问档位：" + section);
        assertTrue(section.contains("不要改去全盘搜索"), "拦住之后不许退化成全盘搜索：" + section);
    }

    /**
     * 已删除的旧指南不许再被引用：上一版提示词点名 {@code extension-packs-guide.html}，
     * 而它在 {3ce1c73a} 里已被删除，模型照着读必然扑空。这条断言把「别写回去」变成可执行契约。
     */
    @Test
    void sectionDoesNotPointAtTheRetiredGuide() {
        String section = new ProductDocsPrompt().load();
        assertFalse(section.contains("extension-packs-guide"),
                "旧指南已随插件体系重构删除，再点名只会让模型去读一个不存在的文件");
        assertFalse(section.toLowerCase().contains("aether"),
                "历史包名已废弃，提示词里不许再出现，否则会引导模型去猜过期路径");
    }

    /** 尾换行会在 String.join("\n\n", ...) 里多出一个空行，段与段之间就会拉开。 */
    @Test
    void sectionHasNoTrailingBlankLine() {
        String section = new ProductDocsPrompt().load();
        assertFalse(section.endsWith("\n"), "段落末尾不能带换行");
        assertFalse(section.isBlank(), "段落不能为空，否则等于没注入");
    }
}
