package com.summit.dp.speech.infrastructure.download;

import com.summit.dp.speech.domain.model.SpeechModelManifest;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 压缩包解压：剥掉单一顶层目录、跳过链接、越界路径必须整包拒绝。 */
class SpeechArtifactExtractorTest {

    @TempDir
    Path tempDir;

    @Test
    void stripsTheSingleTopDirectoryAndSkipsLinks() throws IOException {
        Path archive = archiveOf(
                file("whisper-tiny/tokens.txt", "tokens"),
                symlink("whisper-tiny/evil-link", "/etc/passwd"));
        Path target = Files.createDirectories(tempDir.resolve("out"));

        SpeechArtifactExtractor.extract(archive, "whisper-tiny.tar.bz2", target, () -> false);

        assertEquals("tokens", Files.readString(target.resolve("tokens.txt")));
        // 链接条目直接跳过：落盘后既不是文件也不是指向别处的链接。
        assertFalse(Files.exists(target.resolve("evil-link")));
    }

    @Test
    void rejectsEntriesThatEscapeTheTargetDirectory() throws IOException {
        Path archive = archiveOf(file("pkg/../evil.txt", "pwned"));
        Path target = Files.createDirectories(tempDir.resolve("out"));

        assertThrows(IOException.class,
                () -> SpeechArtifactExtractor.extract(archive, "pkg.tar.bz2", target, () -> false));
        assertFalse(Files.exists(tempDir.resolve("evil.txt")));
        assertFalse(Files.exists(target.getParent().resolve("evil.txt")));
    }

    @Test
    void requiredFilesGateTheArtifactSpec() {
        SpeechModelManifest.ArtifactSpec complete = new SpeechModelManifest.ArtifactSpec(
                "https://example.test/a.tar.bz2", null, "abc", List.of("tokens.txt"), List.of());
        // 缺 sha256 要给明确原因，绝不静默跳过校验。
        SpeechModelManifest.ArtifactSpec noDigest = new SpeechModelManifest.ArtifactSpec(
                "https://example.test/a.tar.bz2", null, null, List.of("tokens.txt"), List.of());

        assertTrue(complete.isDownloadable());
        assertFalse(noDigest.isDownloadable());
        assertEquals("清单缺少校验摘要(sha256)", noDigest.unavailableReason());
    }

    @Test
    void pruneDropsListedFilesButKeepsRequiredOnes() throws IOException {
        SpeechModelManifest.ArtifactSpec artifact = new SpeechModelManifest.ArtifactSpec(
                "https://example.test/a.tar.bz2", null, "abc", List.of("tokens.txt"), List.of("rule.far"));
        Path dir = Files.createDirectory(tempDir.resolve("prune-target"));
        Files.writeString(dir.resolve("tokens.txt"), "tokens");
        Files.writeString(dir.resolve("rule.far"), "huge rules");

        SpeechArtifactDownloader.pruneUnused(dir, artifact);

        assertTrue(Files.isRegularFile(dir.resolve("tokens.txt")));
        assertFalse(Files.exists(dir.resolve("rule.far")));
    }

    @Test
    void pruneOverlappingRequiredFilesIsRejectedAtLoadTime() {
        assertThrows(IllegalArgumentException.class, () -> new SpeechModelManifest.ArtifactSpec(
                "https://example.test/a.tar.bz2", null, "abc", List.of("tokens.txt"), List.of("tokens.txt")));
        assertThrows(IllegalArgumentException.class, () -> new SpeechModelManifest.ArtifactSpec(
                "https://example.test/a.tar.bz2", null, "abc", List.of("tokens.txt"), List.of("rule.fst"),
                List.of("rule.fst")));
    }

    @Test
    void catalogLoadsDeclaredRuleFstsFromManifest() {
        com.summit.dp.speech.infrastructure.catalog.ClasspathSpeechModelCatalog catalog =
                new com.summit.dp.speech.infrastructure.catalog.ClasspathSpeechModelCatalog(
                        new com.fasterxml.jackson.databind.ObjectMapper());

        assertEquals(List.of("phone.fst", "date.fst", "number.fst", "new_heteronym.fst"),
                catalog.findModel("vits-melo-tts-zh_en").orElseThrow().artifacts().ruleFsts());
        assertEquals(List.of("rule.fst"),
                catalog.findModel("vits-icefall-zh-aishell3").orElseThrow().artifacts().ruleFsts());
    }

    /** 归档条目：普通文件带内容，符号链接带目标。 */
    private record Entry(String name, String content, String linkTarget) {
    }

    private static Entry file(String name, String content) {
        return new Entry(name, content, null);
    }

    private static Entry symlink(String name, String target) {
        return new Entry(name, null, target);
    }

    private Path archiveOf(Entry... entries) throws IOException {
        Path archive = tempDir.resolve("artifact.tar.bz2");
        try (OutputStream out = Files.newOutputStream(archive);
             TarArchiveOutputStream tar = new TarArchiveOutputStream(new BZip2CompressorOutputStream(out))) {
            for (Entry entry : entries) {
                if (entry.linkTarget() != null) {
                    TarArchiveEntry link = new TarArchiveEntry(entry.name(), TarConstants.LF_SYMLINK);
                    link.setLinkName(entry.linkTarget());
                    tar.putArchiveEntry(link);
                    tar.closeArchiveEntry();
                    continue;
                }
                byte[] data = entry.content().getBytes(StandardCharsets.UTF_8);
                TarArchiveEntry regular = new TarArchiveEntry(entry.name());
                regular.setSize(data.length);
                tar.putArchiveEntry(regular);
                tar.write(data);
                tar.closeArchiveEntry();
            }
        }
        return archive;
    }
}
