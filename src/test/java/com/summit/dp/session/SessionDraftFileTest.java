package com.summit.dp.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.domain.model.SessionDraft;
import com.summit.dp.session.domain.model.SessionDraftImage;
import com.summit.dp.session.infrastructure.draft.LocalSessionDraftFileStore;
import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 草稿文件落盘的本机实现：{@code <data.dir>/drafts/<sessionId>.json}。
 *
 * <p>直接 new 实现类，不起 Spring：这一层要守的是「文件的形态」——
 * 原子替换不留 {@code .tmp}、超限不落盘、坏文件当没有、枚举不把临时文件当草稿。</p>
 *
 * <p>每条用例都用独立临时目录（{@link TempDir}），断言的是真实文件系统的行为，
 * 不用内存桩替代 —— 「有没有留下半份文件」只能在真盘上看。</p>
 */
class SessionDraftFileTest {

    private static final long SESSION_ID = 880001L;
    private static final String DRAFT_FILE = SESSION_ID + ".json";
    private static final String TEMP_FILE = DRAFT_FILE + ".tmp";
    private static final Path DRAFTS = Path.of("drafts");

    @TempDir
    Path dataDir;

    private ObjectMapper mapper;

    @BeforeEach
    void setup() {
        mapper = new ObjectMapper().findAndRegisterModules();
    }

    /** 正常写入：最终文件在、内容可读回、目录里没有 {@code .tmp} 残留。 */
    @Test
    @DisplayName("写入后 drafts/<id>.json 存在、可读回，且没有 .tmp 残留")
    void writePublishesOneCompleteFileWithoutLeftoverTempFile() throws IOException {
        LocalSessionDraftFileStore store = store(200_000);

        store.write(SESSION_ID, "还没发出去的一段话", List.of(new SessionDraftImage("img-1", "截图.png")));

        assertTrue(Files.isRegularFile(dataDir.resolve(DRAFTS).resolve(DRAFT_FILE)),
                "草稿必须落在 drafts/<sessionId>.json");
        assertFalse(Files.exists(dataDir.resolve(DRAFTS).resolve(TEMP_FILE)),
                "原子替换完成后不该留下 .tmp");
        assertEquals(List.of(DRAFT_FILE), namesInDraftDir(),
                "草稿目录里应当只有那一个最终文件（写入过程不能留下任何中间产物）");

        SessionDraft read = store.read(SESSION_ID).orElseThrow();
        assertEquals("还没发出去的一段话", read.text());
        assertEquals(List.of(new SessionDraftImage("img-1", "截图.png")), read.images());
    }

    /**
     * 超过正文上限：抛业务异常，且**一个字节都不落盘**。
     *
     * <p>先校验后写：若先写临时文件再校验，磁盘上会留下一个永远没人认领的草稿。</p>
     */
    @Test
    @DisplayName("超过 input-max-chars 的正文：抛异常且不落盘")
    void oversizedDraftIsRejectedBeforeAnythingHitsTheDisk() {
        LocalSessionDraftFileStore store = store(4);

        ClientException failure = assertThrows(ClientException.class,
                () -> store.write(SESSION_ID, "超出上限啦", List.of()),
                "超出上限必须抛业务异常（用户可见的业务提示）");

        assertTrue(failure.getMessage().contains("4"), "文案要说清上限是多少，实际: " + failure.getMessage());
        assertFalse(Files.exists(dataDir.resolve(DRAFTS).resolve(DRAFT_FILE)), "超限内容绝不能落盘");
        assertFalse(Files.exists(dataDir.resolve(DRAFTS).resolve(TEMP_FILE)), "也不许留下临时文件");
        assertTrue(store.read(SESSION_ID).isEmpty(), "没有落盘，读回来必须是空的");
    }

    /**
     * 上限按 **code point** 算：一个 emoji 算一个字符。
     *
     * <p>按 {@code String.length()} 算会把表情符号算成 2 个，用户明明没超也被拒。</p>
     */
    @Test
    @DisplayName("上限按 code point 计：4 个 emoji 在 4 字符上限内可落盘")
    void limitCountsCodePointsNotUtf16Units() {
        LocalSessionDraftFileStore store = store(4);

        store.write(SESSION_ID, "🐍🐍🐍🐍", List.of());

        assertEquals("🐍🐍🐍🐍", store.read(SESSION_ID).orElseThrow().text(),
                "4 个 emoji 是 4 个 code point，必须允许落盘");
    }

    /** 文件被手改坏：读回空草稿，不抛 —— 草稿坏了不能连会话都切不了。 */
    @Test
    @DisplayName("文件内容损坏时 read 返回 empty，不抛异常")
    void corruptedFileIsTreatedAsNoDraft() throws IOException {
        LocalSessionDraftFileStore store = store(200_000);
        Files.createDirectories(dataDir.resolve(DRAFTS));
        Files.writeString(dataDir.resolve(DRAFTS).resolve(DRAFT_FILE), "{这不是 JSON");

        Optional<SessionDraft> read = store.read(SESSION_ID);

        assertTrue(read.isEmpty(), "坏文件必须按「没有草稿」处理");
    }

    /** 删除：文件消失；枚举只认 {@code <数字>.json}，临时文件与非数字文件名都不算草稿。 */
    @Test
    @DisplayName("delete 后文件消失；listSessionIds 不返回 .tmp 与非数字文件名")
    void deleteRemovesTheFileAndListingIgnoresTempFiles() throws IOException {
        LocalSessionDraftFileStore store = store(200_000);
        store.write(SESSION_ID, "第一份草稿", List.of());
        store.write(SESSION_ID + 1, "第二份草稿", List.of());
        Path drafts = dataDir.resolve(DRAFTS);
        // 模拟「上一次进程崩在写完临时文件、还没改名」：死文件，不该被当成草稿。
        Files.writeString(drafts.resolve("999999.json.tmp"), "{}");
        Files.writeString(drafts.resolve("not-a-number.json"), "{}");

        List<Long> listed = store.listSessionIds(100);

        assertEquals(List.of(SESSION_ID, SESSION_ID + 1), listed.stream().sorted().toList(),
                "枚举结果必须只有真正的草稿文件，实际: " + listed);

        store.delete(List.of(SESSION_ID));

        assertFalse(Files.exists(drafts.resolve(DRAFT_FILE)), "delete 后草稿文件必须消失");
        assertTrue(Files.exists(drafts.resolve((SESSION_ID + 1) + ".json")), "不该误删别的会话草稿");
        assertEquals(List.of(SESSION_ID + 1), store.listSessionIds(100));
    }

    /**
     * 空正文且没有图片等价于清空：不留空壳文件。
     *
     * <p>留着空文件会让「这个会话有没有草稿」多出一种既非「有」也非「没有」的状态。</p>
     */
    @Test
    @DisplayName("空正文 + 无图片等价清空：不留下空壳文件")
    void blankWriteClearsInsteadOfLeavingAnEmptyShell() throws IOException {
        LocalSessionDraftFileStore store = store(200_000);
        store.write(SESSION_ID, "先写一点东西", List.of());

        store.write(SESSION_ID, "   ", List.of());

        assertFalse(Files.exists(dataDir.resolve(DRAFTS).resolve(DRAFT_FILE)), "空内容等价清空");
        assertTrue(store.read(SESSION_ID).isEmpty());
    }

    /** 构造被测实现：数据目录 + 正文上限 + 与生产同款的 JSON 配置。 */
    private LocalSessionDraftFileStore store(int maxChars) {
        return new LocalSessionDraftFileStore(dataDir.toString(), maxChars, mapper);
    }

    /** 草稿目录下的文件名清单（目录不存在时为空）。 */
    private List<String> namesInDraftDir() throws IOException {
        Path drafts = dataDir.resolve(DRAFTS);
        if (!Files.isDirectory(drafts)) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(drafts)) {
            return children.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
