package com.summit.dp.shared.utils;

import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.shared.exception.ClientException;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 上传附件（图片、Office 文档与纯文本）的唯一校验入口：数量、体积、MIME 与格式白名单都只在这里。
 *
 * <p>为什么是静态规则而非 bean：它只持有纯数据白名单、没有外部依赖也没有状态，
 * 上传受理、存储校验、聊天解析与工具读取多处共用，做成 bean 反而要把构造参数一路往上传。</p>
 */
public final class UploadRules {

    /** 单张图片体积上限：与 multipart 入口解耦，图片单独守 10MB。 */
    public static final long IMAGE_MAX_BYTES = 10L * 1024 * 1024;
    /** 单个文档/文本附件体积上限。 */
    public static final long DOCUMENT_MAX_BYTES = 20L * 1024 * 1024;
    /** 单条消息最多附带的文档/文本附件数量。 */
    public static final int MAX_DOCUMENT_COUNT = 5;

    /** 图片白名单：既能落盘也能送模型的格式，值同时是附件文件名用的后缀。 */
    private static final Map<String, String> IMAGE_EXTENSIONS = Map.of(
            "image/png", "png",
            "image/jpeg", "jpg",
            "image/webp", "webp",
            "image/gif", "gif");

    /**
     * 支持的文档格式：扩展名 → 标准 MIME。
     *
     * <p>PDF 与 OOXML 同列一张表：受理校验、后缀反查 MIME、类别还原都只读这一张表，
     * 任一格式就不必在每个判据里再单独开一个分支。</p>
     */
    private static final Map<String, String> DOCUMENT_EXTENSIONS = Map.of(
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "pdf", "application/pdf");

    /** PDF 扩展名与 MIME：通过 read_document 按页提取或按页渲染看图，不随用户消息展开正文。 */
    public static final String PDF_EXTENSION = "pdf";
    public static final String PDF_MIME = "application/pdf";

    /** 明确不支持的老版 OLE2 格式：命中时给出转存提示，不引入 poi-scratchpad。 */
    private static final Set<String> LEGACY_OFFICE_EXTENSIONS = Set.of("doc", "ppt", "xls");

    /** 支持按 UTF-8 文本读取的常见扩展名（或无扩展名常见文本文件名）。 */
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            "txt", "md", "markdown", "csv", "tsv", "json", "xml", "yaml", "yml", "toml",
            "ini", "conf", "cfg", "properties", "log", "sql", "html", "htm", "css", "scss", "less",
            "js", "jsx", "mjs", "cjs", "ts", "tsx", "vue", "java", "kt", "kts", "py", "go", "rs",
            "c", "h", "cpp", "hpp", "cs", "rb", "php", "sh", "bash", "zsh", "ps1", "bat", "cmd",
            "gradle", "svg", "env", "gitignore", "dockerfile", "makefile", "readme", "license",
            "rst", "adoc");

    private UploadRules() {
    }

    /** 附件大类：图片、Office 文档或纯文本。 */
    public enum AttachmentKind {
        IMAGE("image"),
        DOCUMENT("document"),
        TEXT("text");

        private final String code;

        AttachmentKind(String code) {
            this.code = code;
        }

        /** 接口层约定的小写类别标识。 */
        public String code() {
            return code;
        }
    }

    /** 经唯一白名单校验后归一的附件类型结果。 */
    public record ResolvedAttachmentType(AttachmentKind kind, String extension, String mime) {
    }

    /** 图片张数上限：一条消息里的图片总数（含地址与上传）。 */
    public static void ensureImageCount(int count) {
        throwIf(count > SessionMessage.MAX_IMAGE_COUNT,
                "每条消息最多上传 " + SessionMessage.MAX_IMAGE_COUNT + " 张图片");
    }

    /** 文档附件数量上限：防止一次发送过多文件拖垮解析与上下文。 */
    public static void ensureDocumentCount(int count) {
        throwIf(count > MAX_DOCUMENT_COUNT,
                "每条消息最多附带 " + MAX_DOCUMENT_COUNT + " 个文档附件");
    }

    /** 图片单文件体积上限。 */
    public static void ensureImageSize(long bytes) {
        throwIf(bytes <= 0, "图片内容不能为空");
        throwIf(bytes > IMAGE_MAX_BYTES, "单张图片不能超过 " + (IMAGE_MAX_BYTES / 1024 / 1024) + "MB");
    }

    /** 文档/文本单文件体积上限。 */
    public static void ensureDocumentSize(long bytes) {
        throwIf(bytes <= 0, "附件内容不能为空");
        throwIf(bytes > DOCUMENT_MAX_BYTES, "单个文档附件不能超过 " + (DOCUMENT_MAX_BYTES / 1024 / 1024) + "MB");
    }

    /** 校验并归一图片 MIME（去空白、小写）；调用方用返回值，避免各自 trim 出不同结果。 */
    public static String requireImageMime(String mime) {
        String normalized = mime == null ? "" : mime.trim().toLowerCase(Locale.ROOT);
        throwIf(!normalized.startsWith("image/"), "只支持上传图片文件");
        return normalized;
    }

    /** 图片白名单内的格式返回扩展名，不支持的按原有文案拒绝。 */
    public static String requireSupportedImageFormat(String mime) {
        String extension = imageExtension(mime);
        throwIf(extension == null, "暂不支持的图片格式: " + mime);
        return extension;
    }

    /**
     * 校验上传图片并返回统一附件类型描述。
     *
     * @param mime 客户端上报的 MIME
     * @return 归一后的图片类型（含扩展名与规范化 MIME）
     */
    public static ResolvedAttachmentType requireSupportedImage(String mime) {
        String normalized = requireImageMime(mime);
        String extension = requireSupportedImageFormat(normalized);
        return new ResolvedAttachmentType(AttachmentKind.IMAGE, extension, normalized);
    }

    /** 图片白名单查询：不支持返回 {@code null}，供只判断可落盘性、不需要抛错的流程使用。 */
    public static String imageExtension(String mime) {
        return mime == null ? null : IMAGE_EXTENSIONS.get(mime.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * 图片后缀 → MIME（读草稿图片时按文件名还原 Content-Type）。
     *
     * <p>反向查询只走同一张白名单：另写一份后缀表就会和 {@link #imageExtension(String)} 各说各话。</p>
     */
    public static String imageMimeByExtension(String extension) {
        if (extension == null) {
            return null;
        }
        String normalized = extension.trim().toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : IMAGE_EXTENSIONS.entrySet()) {
            if (entry.getValue().equals(normalized)) {
                return entry.getKey();
            }
        }
        return null;
    }

    /**
     * 校验非图片附件（Office 文档或文本），返回唯一归一后的类别、落盘后缀与 MIME。
     *
     * <p>优先依据文件名后缀判定：浏览器对 {@code .md}/{@code .ts}/{@code .docx} 常上报空串或
     * {@code application/octet-stream}，仅靠 Content-Type 会误杀大量合法文件。</p>
     */
    public static ResolvedAttachmentType requireSupportedDocument(String originalFilename, String contentType) {
        String ext = extractExtension(originalFilename);
        String normalizedMime = normalizeMime(contentType);

        if (!ext.isEmpty()) {
            if (LEGACY_OFFICE_EXTENSIONS.contains(ext)) {
                throw new ClientException("暂不支持老版 Office 格式（." + ext + "），请先另存为 .docx/.pptx/.xlsx");
            }
            if (IMAGE_EXTENSIONS.containsValue(ext)) {
                throw new ClientException("图片请通过图片上传通道附带");
            }
            if (DOCUMENT_EXTENSIONS.containsKey(ext)) {
                return new ResolvedAttachmentType(AttachmentKind.DOCUMENT, ext, DOCUMENT_EXTENSIONS.get(ext));
            }
            if (TEXT_EXTENSIONS.contains(ext)) {
                return new ResolvedAttachmentType(AttachmentKind.TEXT, ext, "text/plain");
            }
            throw new ClientException("暂不支持的文件格式: ." + ext);
        }

        if (normalizedMime.startsWith("image/")) {
            throw new ClientException("图片请通过图片上传通道附带");
        }
        String documentExt = documentExtensionByMime(normalizedMime);
        if (documentExt != null) {
            return new ResolvedAttachmentType(AttachmentKind.DOCUMENT, documentExt, normalizedMime);
        }
        if (normalizedMime.startsWith("text/")) {
            return new ResolvedAttachmentType(AttachmentKind.TEXT, "txt", "text/plain");
        }
        throw new ClientException("暂不支持的附件格式，请确认文件扩展名");
    }

    /**
     * 上传附件的统一分类入口：按同一批白名单判定它走图片通道还是文档/文本通道。
     *
     * <p>重发的「新增附件」图片与文档共用一个文件字段，请求不声明类别 —— 否则客户端可以声称
     * 一张图是文档来绕过图片张数上限。后缀与 MIME 任一指向图片即按图片校验（浏览器对图片常上报
     * 空串或 {@code application/octet-stream}，只信 MIME 会误杀），其余交给
     * {@link #requireSupportedDocument(String, String)}。</p>
     */
    public static ResolvedAttachmentType requireSupportedAttachment(String originalFilename, String contentType) {
        String extension = extractExtension(originalFilename);
        String normalizedMime = normalizeMime(contentType);
        if (IMAGE_EXTENSIONS.containsValue(extension)) {
            return requireSupportedImage(imageMimeByExtension(extension));
        }
        if (normalizedMime.startsWith("image/")) {
            return requireSupportedImage(normalizedMime);
        }
        return requireSupportedDocument(originalFilename, contentType);
    }

    /** 文档/文本后缀 → MIME；不在白名单返回 {@code null}。 */
    public static String documentMimeByExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            return null;
        }
        String normalized = extension.trim().toLowerCase(Locale.ROOT);
        String documentMime = DOCUMENT_EXTENSIONS.get(normalized);
        if (documentMime != null) {
            return documentMime;
        }
        return TEXT_EXTENSIONS.contains(normalized) ? "text/plain" : null;
    }

    /** 是否为 PDF 扩展名。 */
    public static boolean isPdfExtension(String extension) {
        return extension != null && PDF_EXTENSION.equals(extension.trim().toLowerCase(Locale.ROOT));
    }

    /** 后缀是否为受支持的 Office 文档、PDF 或纯文本（不含图片）。 */
    public static boolean isSupportedDocumentExtension(String extension) {
        return documentMimeByExtension(extension) != null;
    }

    /** 后缀是否为会话附件允许的任意受支持格式（图片、文档或纯文本）。 */
    public static boolean isSupportedAttachmentExtension(String extension) {
        return imageMimeByExtension(extension) != null || isSupportedDocumentExtension(extension);
    }

    /** 根据落盘后缀还原类别（{@code "document"} / {@code "text"}），不在白名单返回 {@code null}。 */
    public static AttachmentKind documentKindByExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            return null;
        }
        String normalized = extension.trim().toLowerCase(Locale.ROOT);
        if (DOCUMENT_EXTENSIONS.containsKey(normalized)) {
            return AttachmentKind.DOCUMENT;
        }
        return TEXT_EXTENSIONS.contains(normalized) ? AttachmentKind.TEXT : null;
    }

    /** 只读暴露文本扩展名集合，供纯文本提取器与白名单保持同源。 */
    public static Set<String> textExtensions() {
        return TEXT_EXTENSIONS;
    }

    /** 按文件名提取小写后缀；对无点号的常见文本文件名（如 Dockerfile、Makefile）直接识别。 */
    public static String extractExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        String normalized = filename.replace('\\', '/');
        String base = normalized.substring(normalized.lastIndexOf('/') + 1).trim();
        if (base.isEmpty()) {
            return "";
        }
        int dot = base.lastIndexOf('.');
        if (dot >= 0 && dot < base.length() - 1) {
            return base.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
        }
        String lowerBase = base.toLowerCase(Locale.ROOT);
        return TEXT_EXTENSIONS.contains(lowerBase) ? lowerBase : "";
    }

    /** 拦截老版 OLE2 格式：供工作区读文档工具与上传入口共用同一套提示。 */
    public static void rejectIfLegacyOffice(String extension) {
        if (extension != null && LEGACY_OFFICE_EXTENSIONS.contains(extension.trim().toLowerCase(Locale.ROOT))) {
            throw new ClientException("暂不支持老版 Office 格式（." + extension.trim().toLowerCase(Locale.ROOT)
                    + "），请先另存为 .docx/.pptx/.xlsx");
        }
    }

    private static String documentExtensionByMime(String mime) {
        for (Map.Entry<String, String> entry : DOCUMENT_EXTENSIONS.entrySet()) {
            if (entry.getValue().equals(mime)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static String normalizeMime(String mime) {
        if (mime == null) {
            return "";
        }
        String trimmed = mime.trim().toLowerCase(Locale.ROOT);
        int semicolon = trimmed.indexOf(';');
        return (semicolon >= 0 ? trimmed.substring(0, semicolon) : trimmed).trim();
    }

    private static void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
