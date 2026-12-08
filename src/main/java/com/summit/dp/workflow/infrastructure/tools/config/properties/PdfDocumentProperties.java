package com.summit.dp.workflow.infrastructure.tools.config.properties;

import com.summit.dp.shared.exception.ClientException;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * PDF 文档读取与分页渲染的配置属性。
 *
 * <p>单次分页上限、渲染分辨率与超时均集中于此，避免模型按全本或超高 DPI 把上下文预算与堆内存撑爆。</p>
 */
@ConfigurationProperties(prefix = "lingxi.tools.document.pdf")
public class PdfDocumentProperties {

    private static final int MIN_DPI = 72;
    private static final int MAX_DPI = 300;

    /** 文本模式单次最多读取页数。 */
    private int maxTextPages = 10;
    /** 图片模式单次最多渲染页数。 */
    private int maxImagePages = 3;
    /** 图片模式渲染 DPI。 */
    private int renderDpi = 150;
    /** 消息索引卡片最多列出的书签目录条数（0 表示不附带目录）。 */
    private int outlineMaxEntries = 20;
    /** 单次 PDF 探查、抽字或渲染硬超时。 */
    private Duration timeout = Duration.ofSeconds(20);

    public int getMaxTextPages() {
        return maxTextPages;
    }

    public void setMaxTextPages(int maxTextPages) {
        throwIf(maxTextPages < 1, "PDF 文本模式单次最大页数不能小于 1");
        this.maxTextPages = maxTextPages;
    }

    public int getMaxImagePages() {
        return maxImagePages;
    }

    public void setMaxImagePages(int maxImagePages) {
        throwIf(maxImagePages < 1, "PDF 图片模式单次最大页数不能小于 1");
        this.maxImagePages = maxImagePages;
    }

    public int getRenderDpi() {
        return renderDpi;
    }

    public void setRenderDpi(int renderDpi) {
        throwIf(renderDpi < MIN_DPI || renderDpi > MAX_DPI,
                "PDF 图片渲染 DPI 必须在 " + MIN_DPI + "~" + MAX_DPI + " 之间");
        this.renderDpi = renderDpi;
    }

    public int getOutlineMaxEntries() {
        return outlineMaxEntries;
    }

    public void setOutlineMaxEntries(int outlineMaxEntries) {
        throwIf(outlineMaxEntries < 0, "PDF 目录条目上限不能为负数");
        this.outlineMaxEntries = outlineMaxEntries;
    }

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        throwIf(timeout == null || timeout.compareTo(Duration.ofSeconds(1)) < 0,
                "PDF 读取超时时长不能小于 1 秒");
        this.timeout = timeout;
    }

    private static void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
