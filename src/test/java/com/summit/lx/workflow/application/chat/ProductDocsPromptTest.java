package com.summit.lx.workflow.application.chat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 产品文档段的契约测试。
 *
 * <p>这一段解决的具体问题：用户问「这个功能怎么用」时，模型手上没有文档只能靠印象编，
 * 或者反过来得让用户每次手动贴文档路径。上一版只给应用内的 {@code /docs} 相对路径，
 * 打包后它落在 {@code app.asar} 内部 —— 文件工具读不了，模型于是全盘扫描找文档。</p>
 *
 * <p>所以本段的核心契约不是「写了 /docs」，而是「给出了这台机器上能直接读的绝对路径」，
 * 并且清单覆盖随包分发的每一篇文档 —— 漏一篇，问那个主题的模型就只能去读源码反推，
 * 而安装版没有源码。</p>
 */
class ProductDocsPromptTest {

    /** 安装目录里指南的实际位置，与 electron-builder 的 extraResources 目标一致。 */
    private static void installGuides(Path installRoot) throws IOException {
        for (String file : List.of(ProductDocsPrompt.PLUGINS_GUIDE_FILE, ProductDocsPrompt.MCP_GUIDE_FILE)) {
            Path guide = installRoot.resolve(ProductDocsPrompt.PACKAGED_DOCS_DIRECTORY).resolve(file);
            Files.createDirectories(guide.getParent());
            Files.writeString(guide, "# 指南\n");
        }
    }

    /** 开发态的真源：仓库里这两篇文档。 */
    private static Path[] checkoutSources(Path checkout) throws IOException {
        List<String> sources = List.of(ProductDocsPrompt.SOURCE_GUIDE_PATH, ProductDocsPrompt.MCP_SOURCE_GUIDE_PATH);
        Path[] resolved = new Path[sources.size()];
        for (int i = 0; i < sources.size(); i++) {
            resolved[i] = checkout.resolve(sources.get(i));
            Files.createDirectories(resolved[i].getParent());
            Files.writeString(resolved[i], "# 指南\n");
        }
        return resolved;
    }

    /** 每一篇随包文档都要在清单里点名，漏掉的那篇等于没分发。 */
    @Test
    void sectionListsEveryShippedGuide() {
        String section = new ProductDocsPrompt().load();
        assertTrue(section.startsWith("# Product Documentation"), "段落要有独立标题，便于在整段提示词里定位");
        assertTrue(section.contains(ProductDocsPrompt.PLUGINS_GUIDE_FILE), "必须点名插件指南文件名，模型才知道该读哪份");
        assertTrue(section.contains(ProductDocsPrompt.MCP_GUIDE_FILE), "MCP 指南同样要点名：问「怎么加个 MCP 服务」时模型得知道去读哪一份");
    }

    /**
     * 打包后的真实形态：安装目录 + extraResources 落点。
     *
     * <p>这条是本次修复的正题 —— 缺了绝对路径，模型只能靠猜目录名或全盘搜索。</p>
     */
    @Test
    void sectionCarriesTheAbsoluteGuidePathsOfTheInstalledApplication(@TempDir Path installRoot) throws IOException {
        installGuides(installRoot);

        String section = new ProductDocsPrompt(installRoot.toString()).load();

        List<String> files = List.of(ProductDocsPrompt.PLUGINS_GUIDE_FILE, ProductDocsPrompt.MCP_GUIDE_FILE);
        for (String file : files) {
            String path = installRoot.resolve(ProductDocsPrompt.PACKAGED_DOCS_DIRECTORY).resolve(file).toString();
            assertTrue(section.contains(path), "必须直接给出安装目录下的指南绝对路径：" + path + "\n" + section);
        }
        assertFalse(section.contains("`/docs`"), "不许再退回应用内相对路径，它在打包态读不到");
    }

    /** 开发态：安装位置是仓库根，指南真源在 plugins/ 与 docs/product/ 下。 */
    @Test
    void sectionFallsBackToTheSourceGuidesInADevelopmentCheckout(@TempDir Path checkout) throws IOException {
        Path[] sources = checkoutSources(checkout);

        String section = new ProductDocsPrompt(checkout.toString()).load();

        for (Path source : sources) {
            assertTrue(section.contains(source.toString()), "开发态要指向仓库里的指南真源：" + source + "\n" + section);
        }
    }

    /**
     * 两处都不存在时不许编造绝对路径。
     *
     * <p>给一个必然读不到的绝对路径比给相对说明更糟：模型会照着读、失败，然后开始全盘搜索。</p>
     */
    @Test
    void sectionDoesNotInventAnAbsolutePathWhenNoGuideExists(@TempDir Path emptyDirectory) {
        String section = new ProductDocsPrompt(emptyDirectory.toString()).load();

        assertTrue(section.contains("installation directory"), "找不到文档时退回「安装目录下」的相对说明：" + section);
        assertFalse(section.contains(emptyDirectory.toString()), "不许把不存在的路径写成事实：" + section);
    }

    /** 拿不到安装位置（非 Spring 场景、字段缺失）时不能抛异常，也不能吐出半截正文。 */
    @Test
    void sectionStaysUsableWithoutAnApplicationDirectory() {
        String section = new ProductDocsPrompt("  ").load();
        assertTrue(section.startsWith("# Product Documentation"), section);
        assertTrue(section.contains(ProductDocsPrompt.PACKAGED_DOCS_DIRECTORY), "必须说明文档在安装目录的哪个子目录：" + section);
    }

    /**
     * 清单里的开发态真源路径必须真的存在。
     *
     * <p>两篇文档任一被改名或搬家，模型在下一次开发态提问里就会读到不存在的路径；
     * 这条断言把「清单与仓库对不上」提前到测试阶段爆出来。</p>
     */
    @Test
    void guideSourcesExistInThisRepository() {
        assertTrue(Files.isRegularFile(Path.of(ProductDocsPrompt.SOURCE_GUIDE_PATH)), "插件指南真源不存在");
        assertTrue(Files.isRegularFile(Path.of(ProductDocsPrompt.MCP_SOURCE_GUIDE_PATH)), "MCP 指南真源不存在");
    }

    /** 回答口径：先读、禁猜、禁全盘扫描、缺文档如实说、冲突以实现为准、被权限拦住时的退路。 */
    @Test
    void sectionStatesTheAnsweringRules() {
        String section = new ProductDocsPrompt().load();
        assertTrue(section.contains("read the documents below first"), "必须要求先读文档再回答产品问题");
        assertTrue(section.contains("do not guess from memory"), "必须明确禁止凭印象编造产品行为");
        assertTrue(section.contains("do not scan the workspace or the whole disk first"), "必须明确禁止全盘扫描：" + section);
        assertTrue(section.contains("tell the user honestly"), "缺文档时必须如实说明，不许编");
        assertTrue(section.contains("treat the implementation as authoritative"), "文档与实现冲突时要以实现为准，否则会照着过期文档误导用户");
        assertTrue(section.contains("FULL_FILESYSTEM_ACCESS"), "被工作区权限拦住时，要告诉用户切到完全访问档位：" + section);
        assertTrue(section.contains("instead of searching the whole disk"), "拦住之后不许退化成全盘搜索：" + section);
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
