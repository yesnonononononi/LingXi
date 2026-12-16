package com.summit.dp.shared;

import com.summit.dp.shared.config.H2SchemaInitializer;
import com.summit.dp.shared.persistence.schema.SchemaScript;
import com.summit.dp.shared.persistence.schema.SchemaScriptLoader;
import com.summit.dp.shared.storage.H2Storage;
import com.summit.dp.shared.support.H2TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * H2 建库的幂等/可重入/指纹守卫（全部跑真实 H2 文件库，禁用内存库）。
 *
 * <p>覆盖 T02 的五条完成判据：首装 executed=1、重复启动 executed=0、半途失败可重入补齐、
 * 已登记脚本被改动必须拒绝、期望表清单全存在才算建库完成。外加两条「从 SQLite 抄写法」的
 * 负向守卫（破坏性语句、{@code AUTOINCREMENT}）。</p>
 */
class H2SchemaMigrationTest {

    private final SchemaScriptLoader loader = new SchemaScriptLoader();
    private final List<H2TestDatabase> databases = new ArrayList<>();

    @Test
    void existingBaselineAddsIncrementalColumnsWithoutRewritingItsChecksum() {
        H2TestDatabase database = newDatabase("incremental-upgrade");
        H2SchemaInitializer initializer = new H2SchemaInitializer();
        assertEquals(1, initializer.initialize(database, List.of(baselineScript())));
        assertEquals(loader.load(H2Storage.SCHEMA_LOCATION).size() - 1, initializer.initialize(database));
        // V22 追加的会话置顶列：只验「增量脚本真的生效且列约束没走样」，不绑定易变的默认值文本。
        assertEquals("1", database.queryString("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS"
                + " WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_NAME='SESSION' AND COLUMN_NAME='IS_PINNED'"),
                "增量脚本追加的列必须存在");
        assertEquals("NO", database.queryString("SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS"
                + " WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_NAME='SESSION' AND COLUMN_NAME='IS_PINNED'"),
                "置顶列必须 NOT NULL（可空会让排序出现两种语义）");
        assertEquals(0, initializer.initialize(database));
        // 老库升级路径：退休脚本在已建好的库上也要把配置表删掉（不是只有全新库才干净）。
        for (String table : H2SchemaInitializer.retiredTables()) {
            assertEquals("0", database.queryString("SELECT COUNT(1) FROM INFORMATION_SCHEMA.TABLES"
                            + " WHERE TABLE_SCHEMA = 'PUBLIC' AND UPPER(TABLE_NAME) = '"
                            + table.toUpperCase(Locale.ROOT) + "'"),
                    "老库升级后退休表也必须消失: " + table);
        }
    }

    @Test
    @DisplayName("V20 旧库登记了补 IF NOT EXISTS 前的指纹 → 仍能正常升级启动，但未知指纹照常拒绝")
    void v20LegacyPreIdempotentChecksumRemainsAcceptable() {
        H2TestDatabase database = newDatabase("v20-legacy");
        H2SchemaInitializer initializer = new H2SchemaInitializer();
        List<SchemaScript> all = loader.load(H2Storage.SCHEMA_LOCATION);
        List<SchemaScript> upTo19 = all.stream().filter(script -> script.version() < 20).toList();
        String legacyV20Sql = "-- 回滚标记：该文件在这次执行里的最后一条记录一旦被按基线回填，就在这里留时间戳。\n"
                + "-- 只标记「最后一条」：回滚的判定与展示都以末态记录为准，标记整段历史没有意义。\n"
                + "ALTER TABLE file_record ADD COLUMN rolled_back_at TIMESTAMP(3) NULL;\n";
        String legacyV20Checksum = loader.checksum(legacyV20Sql);
        assertEquals("aeb37bedc799bd8e2e6fda70de2710a0c4e57071d0d2bf91972f53066a7cfd9a", legacyV20Checksum);

        List<SchemaScript> withLegacyV20 = new ArrayList<>(upTo19);
        withLegacyV20.add(new SchemaScript(20, "V20__file_record_rollback.sql", legacyV20Sql, legacyV20Checksum));
        assertEquals(withLegacyV20.size(), initializer.initialize(database, withLegacyV20));

        int remaining = all.size() - withLegacyV20.size();
        assertEquals(remaining, initializer.initialize(database),
                "V20 已登记旧指纹时必须放行并继续执行后续版本脚本");
        assertEquals(0, initializer.initialize(database));

        String modifiedV20 = "ALTER TABLE file_record ADD COLUMN IF NOT EXISTS other_col TIMESTAMP(3) NULL;\n";
        IllegalStateException rejected = assertThrows(IllegalStateException.class,
                () -> initializer.initialize(database, List.of(
                        new SchemaScript(20, "V20__file_record_rollback.sql", modifiedV20,
                                loader.checksum(modifiedV20)))));
        assertTrue(rejected.getMessage().contains("V20__file_record_rollback.sql"));
    }

    @Test
    @DisplayName("退休表之后再写 DDL → 执行前就报「表已退休」，不留给 H2 抛 Table not found")
    void laterScriptCannotReferenceRetiredTable() {
        H2TestDatabase database = newDatabase("retired-reference");
        H2SchemaInitializer initializer = new H2SchemaInitializer();
        List<SchemaScript> scripts = new ArrayList<>(loader.load(H2Storage.SCHEMA_LOCATION));
        int nextVersion = scripts.get(scripts.size() - 1).version() + 1;

        // 复现真实事故：V49 给 V44 已退休的 user_configs 加列（语音模型曾误写成 DDL）。
        String sql = "-- 语音模型配置\n"
                + "ALTER TABLE user_configs ADD COLUMN IF NOT EXISTS speech_model_id BIGINT;\n";
        scripts.add(new SchemaScript(nextVersion, "V" + nextVersion + "__speech_models.sql", sql,
                loader.checksum(sql)));

        IllegalStateException rejected = assertThrows(IllegalStateException.class,
                () -> initializer.initialize(database, scripts));
        assertTrue(rejected.getMessage().contains("已退休"),
                "必须在执行前认出「表已退休」，而不是传成 H2 的 Table not found: " + rejected.getMessage());
        assertTrue(rejected.getMessage().contains("user_configs(V44)"), rejected.getMessage());
        assertEquals("0", database.queryString(
                        "SELECT COUNT(1) FROM schema_version WHERE version = " + nextVersion),
                "被拒的脚本不得登记版本（下次启动仍会重跑并再次被拒）");
    }

    @Test
    @DisplayName("V40 在 V39 旧库上升级：既有固定间隔任务的间隔与状态一字不动，新列按缺省值补齐")
    void scheduledTaskCronColumnsUpgradeOnLegacyDatabase() {
        H2TestDatabase database = newDatabase("v40-legacy");
        H2SchemaInitializer initializer = new H2SchemaInitializer();
        List<SchemaScript> all = loader.load(H2Storage.SCHEMA_LOCATION);
        List<SchemaScript> upTo39 = all.stream().filter(script -> script.version() < 40).toList();
        assertEquals(upTo39.size(), initializer.initialize(database, upTo39));

        database.execute("INSERT INTO scheduled_task (id, input_text, permission_mode, interval_ms,"
                + " retry_interval_percent, success_count, max_consecutive_retries, consecutive_retry_count, status,"
                + " next_run_at, created_at, updated_at)"
                + " VALUES (1, '巡检', 'READ_ONLY_REVIEW', 600000, 10, 0, 0, 0, 'ACTIVE',"
                + " TIMESTAMP '2026-11-01 00:00:00', TIMESTAMP '2026-11-01 00:00:00', TIMESTAMP '2026-11-01 00:00:00')");

        assertEquals(all.size() - upTo39.size(), initializer.initialize(database), "V40 必须能在旧库上执行");

        assertEquals("FIXED_INTERVAL", database.queryString("SELECT schedule_type FROM scheduled_task WHERE id = 1"),
                "历史行按缺省判别码补齐，语义与升级前一致");
        assertEquals("600000", database.queryString("SELECT interval_ms FROM scheduled_task WHERE id = 1"),
                "历史间隔不能被升级改写");
        assertEquals("YES", database.queryString("SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS"
                        + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SCHEDULED_TASK'"
                        + " AND COLUMN_NAME = 'INTERVAL_MS'"),
                "cron 任务没有固定间隔，这一列必须允许为空");
    }

    @Test
    @DisplayName("历史库已登记过撤回的 V43（指令预测度量）→ 升级到 V44 正常放行，退休表删净")
    void legacyWithdrawnV43DatabaseUpgradesCleanlyToV44() {
        H2TestDatabase database = newDatabase("v43-withdrawn-legacy");
        H2SchemaInitializer initializer = new H2SchemaInitializer();
        List<SchemaScript> all = loader.load(H2Storage.SCHEMA_LOCATION);
        List<SchemaScript> upTo42 = all.stream().filter(script -> script.version() < 43).toList();
        String legacyV43Sql = "-- 历史上曾发布又撤回的 V43：指令预测度量\n"
                + "ALTER TABLE instruction_predict ADD COLUMN IF NOT EXISTS prompt_version INT DEFAULT 1;\n"
                + "ALTER TABLE instruction_predict ADD COLUMN IF NOT EXISTS accepted_at TIMESTAMP(3) DEFAULT NULL;\n";
        List<SchemaScript> withLegacyV43 = new ArrayList<>(upTo42);
        withLegacyV43.add(new SchemaScript(43, "V43__instruction_predict_metrics.sql",
                legacyV43Sql, loader.checksum(legacyV43Sql)));
        assertEquals(withLegacyV43.size(), initializer.initialize(database, withLegacyV43));

        // 计数器按「已撤回版本之后还有几个生产脚本」动态取：这个数字随每次新增迁移变化，
        // 写死成 2 只会让每加一个脚本都要回来改断言，而它真正要守的只是「不重跑历史脚本」。
        int scriptsNewerThanWithdrawn = (int) all.stream().filter(script -> script.version() > 43).count();
        assertEquals(scriptsNewerThanWithdrawn, initializer.initialize(database),
                "已撤回的 V43 不应阻断启动，生产脚本只应补执行 43 之后的新版本");
        for (String table : H2SchemaInitializer.retiredTables()) {
            assertEquals("0", database.queryString("SELECT COUNT(1) FROM INFORMATION_SCHEMA.TABLES"
                            + " WHERE TABLE_SCHEMA = 'PUBLIC' AND UPPER(TABLE_NAME) = '"
                            + table.toUpperCase(Locale.ROOT) + "'"),
                    "升级到最新版后退休表必须消失: " + table);
        }
        assertEquals("V44__retire_json_backed_config_tables.sql",
                database.queryString("SELECT script FROM schema_version WHERE version = 44"));
        assertEquals("V45__retire_agent_workspace_team_tables.sql",
                database.queryString("SELECT script FROM schema_version WHERE version = 45"));
        assertEquals(0, initializer.initialize(database));
    }

    @Test
    @DisplayName("V54 在 V53 旧库上升级：运行实例回填工作区，只有空壳工作流主会话仍保持 WORKFLOW")
    void workflowRunsDetachFromChatSessionOnLegacyDatabase() {
        H2TestDatabase database = newDatabase("v54-legacy");
        H2SchemaInitializer initializer = new H2SchemaInitializer();
        List<SchemaScript> all = loader.load(H2Storage.SCHEMA_LOCATION);
        List<SchemaScript> upTo53 = all.stream().filter(script -> script.version() < 54).toList();
        assertEquals(upTo53.size(), initializer.initialize(database, upTo53));

        // 两条历史工作流主会话（一条名下有过聊天轮次、一条只写过消息、一条纯空壳）与一条普通会话；
        // 新代码不再产生工作流主会话，历史存量只能靠迁移分拣。
        database.execute("INSERT INTO session (id, name, root_session_id, workspace_id, source)"
                + " VALUES (101, '聊过天的工作流会话', 0, 7, 'WORKFLOW')");
        database.execute("INSERT INTO session (id, name, root_session_id, workspace_id, source)"
                + " VALUES (102, '空壳工作流会话', 0, 8, 'WORKFLOW')");
        database.execute("INSERT INTO session (id, name, root_session_id, workspace_id, source)"
                + " VALUES (103, '只写过消息的工作流会话', 0, 9, 'WORKFLOW')");
        database.execute("INSERT INTO session (id, name, root_session_id, workspace_id, source)"
                + " VALUES (104, '普通会话', 0, 7, 'USER')");
        database.execute("INSERT INTO chat_turn (id, session_id, status) VALUES (201, 101, 'COMPLETED')");
        database.execute("INSERT INTO session_message (id, session_id, type, content)"
                + " VALUES (301, 103, 'USER', '你好')");
        database.execute("INSERT INTO workflow_runtime (id, workflow_id, workflow_title, workflow_version,"
                + " session_id, status) VALUES (401, 11, '发布流水线', 2, 101, 'SUCCEEDED')");

        assertEquals(all.size() - upTo53.size(), initializer.initialize(database), "V54 必须能在旧库上执行");

        assertEquals("USER", database.queryString("SELECT source FROM session WHERE id = 101"),
                "真聊过天的会话不能因为顺手跑过工作流就从侧栏消失");
        assertEquals("USER", database.queryString("SELECT source FROM session WHERE id = 103"),
                "有消息记录的会话同样恢复为 USER");
        assertEquals("WORKFLOW", database.queryString("SELECT source FROM session WHERE id = 102"),
                "空壳工作流主会话保持 WORKFLOW，新口径下自动隐藏");
        assertEquals("USER", database.queryString("SELECT source FROM session WHERE id = 104"),
                "普通会话的来源一字不动");
        assertEquals("7", database.queryString("SELECT workspace_id FROM workflow_runtime WHERE id = 401"),
                "历史运行必须从绑定的会话回填工作区归属");
        for (String table : List.of("WORKFLOW_RUNTIME", "WORKFLOW_NODE_RUNTIME")) {
            assertEquals("YES", database.queryString("SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS"
                            + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = '" + table + "'"
                            + " AND COLUMN_NAME = 'SESSION_ID'"),
                    "不再写聊天会话 id，历史列必须允许为空: " + table);
        }
        assertEquals(0, initializer.initialize(database));
    }

    @AfterEach
    void cleanUp() {
        for (H2TestDatabase database : databases) {
            database.shutdown();
        }
        databases.clear();
    }

    @Test
    @DisplayName("首装：空目录执行全部版本，业务表齐全并登记脚本与指纹")
    void firstRunCreatesBaselineAndRecordsVersion() {
        H2TestDatabase database = newDatabase("first");
        SchemaScript baseline = baselineScript();

        int executed = new H2SchemaInitializer().initialize(database);

        assertEquals(loader.load(H2Storage.SCHEMA_LOCATION).size(), executed, "空库必须执行全部版本脚本");
        assertEquals(String.valueOf(H2SchemaInitializer.expectedTables().size()),
                database.queryString("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES"
                        + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME <> 'SCHEMA_VERSION'"),
                "业务表数量必须与期望清单一致");
        assertEquals(String.valueOf(executed), database.queryString("SELECT COUNT(*) FROM schema_version"),
                "版本表必须登记全部脚本");
        assertEquals(baseline.checksum(),
                database.queryString("SELECT checksum FROM schema_version WHERE version = 1"),
                "登记的指纹必须等于脚本正文的 SHA-256");
        assertEquals(baseline.filename(),
                database.queryString("SELECT script FROM schema_version WHERE version = 1"));
        assertTrue(database.queryString("SELECT applied_at FROM schema_version WHERE version = 1") != null,
                "登记时间必须落库");
        assertTrue(database.databaseFile().toFile().isFile(),
                "必须是真的文件库: " + database.databaseFile());
        System.out.println("[H2-EVIDENCE] dbFile=" + database.databaseFile()
                + " size=" + database.databaseFile().toFile().length()
                + " tables=" + database.queryColumn("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES"
                + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME <> 'SCHEMA_VERSION' ORDER BY TABLE_NAME")
                + " schema_version=" + database.queryColumn(
                "SELECT version || '|' || script || '|' || checksum || '|' || CAST(applied_at AS VARCHAR)"
                        + " FROM schema_version"));
    }

    @Test
    @DisplayName("重复启动 executed=0：已登记版本直接跳过")
    void secondRunIsNoOp() {
        H2TestDatabase database = newDatabase("second");
        H2SchemaInitializer initializer = new H2SchemaInitializer();
        assertEquals(loader.load(H2Storage.SCHEMA_LOCATION).size(), initializer.initialize(database));

        assertEquals(0, initializer.initialize(database), "第二次建库必须一条都不执行");
        assertEquals(String.valueOf(loader.load(H2Storage.SCHEMA_LOCATION).size()), database.queryString("SELECT COUNT(*) FROM schema_version"));
    }

    @Test
    @DisplayName("只有换行符在 LF/CRLF 之间变化 → 不算脚本被改动，照常启动（工作区被 git/IDE 重写）")
    void lineEndingRewriteIsNotTreatedAsScriptModification() {
        H2TestDatabase database = newDatabase("eol");
        SchemaScript baseline = baselineScript();
        String lf = baseline.content().replace("\r\n", "\n");
        String crlf = lf.replace("\n", "\r\n");
        assertNotEquals(lf, crlf, "基线脚本必须含换行，否则这条用例证明不了任何事");

        assertEquals(1, new H2SchemaInitializer().initialize(database,
                List.of(new SchemaScript(1, baseline.filename(), lf, loader.checksum(lf)))));
        assertEquals(0, new H2SchemaInitializer().initialize(database,
                        List.of(new SchemaScript(1, baseline.filename(), crlf, loader.checksum(crlf)))),
                "正文只差换行符时必须视为同一脚本，不能被指纹守卫拦下");
        assertEquals(0, new H2SchemaInitializer().initialize(database,
                        List.of(new SchemaScript(1, baseline.filename(), lf, loader.checksum(lf)))),
                "反方向（CRLF → LF）同样不能被拦");
    }

    @Test
    @DisplayName("历史库登记的是 raw 口径指纹（按当时原始字节算）→ 升级后仍能启动")
    void legacyRawChecksumStaysAcceptable() {
        H2TestDatabase database = newDatabase("legacy-fingerprint");
        SchemaScript baseline = baselineScript();
        String crlf = baseline.content().replace("\r\n", "\n").replace("\n", "\r\n");
        // 模拟旧版行为：正文带 CRLF，指纹直接对原始字节取 SHA-256（不经规范化）。
        SchemaScript legacy = new SchemaScript(1, baseline.filename(), crlf, rawSha256(crlf));
        assertEquals(1, new H2SchemaInitializer().initialize(database, List.of(legacy)));

        assertEquals(0, new H2SchemaInitializer().initialize(database, List.of(baseline)),
                "库里登记的旧口径指纹必须仍被接受，否则升级即锁死启动");
    }

    @Test
    @DisplayName("历史库登记的是「混用换行符」文件的原始指纹 → 仍能启动（V7 实测就是这个形态）")
    void legacyMixedLineEndingFingerprintStaysAcceptable() {
        H2TestDatabase database = newDatabase("legacy-mixed");
        SchemaScript baseline = baselineScript();
        String[] lines = baseline.content().replace("\r\n", "\n").split("\n", -1);
        StringBuilder mixed = new StringBuilder();
        for (int index = 0; index < lines.length; index++) {
            // 奇数行 CRLF、偶数行 LF：任何「整体换行符变体」都枚举不到这种形态
            mixed.append(lines[index]).append(index % 2 == 0 ? "\r\n" : "\n");
        }
        String mixedContent = mixed.toString();
        assertNotEquals(loader.checksum(mixedContent), rawSha256(mixedContent),
                "混用换行符时两种口径必须不同，否则这条用例没有证明力");

        assertEquals(1, new H2SchemaInitializer().initialize(database,
                List.of(new SchemaScript(1, baseline.filename(), mixedContent, rawSha256(mixedContent)))));
        assertEquals(0, new H2SchemaInitializer().initialize(database,
                        List.of(new SchemaScript(1, baseline.filename(), mixedContent, rawSha256(mixedContent)))),
                "混用换行符的历史指纹必须被接受（按当时原始字节登记，规范化口径复算不出来）");
    }

    @Test
    @DisplayName("改的是一句注释（语义无关但内容变了）→ 仍然拒绝，指纹不是白设的")
    void commentOnlyEditIsStillRejected() {
        H2TestDatabase database = newDatabase("comment-edit");
        SchemaScript baseline = baselineScript();
        assertEquals(1, new H2SchemaInitializer().initialize(database, List.of(baseline)));

        String edited = baseline.content().replace("\n", "\n-- 补一句注释\n");
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new H2SchemaInitializer().initialize(database,
                        List.of(new SchemaScript(1, baseline.filename(), edited, loader.checksum(edited)))));
        assertTrue(failure.getMessage().contains("已被修改"),
                "内容变化必须被抓住，实际=" + failure.getMessage());
    }

    @Test
    @DisplayName("规范化：BOM 与 CRLF 都被抹平，且规范化可重复（幂等）")
    void canonicalizeIsIdempotentAndEolAgnostic() {
        String crlf = "-- 注释\r\nCREATE TABLE IF NOT EXISTS mcp (id VARCHAR(36) PRIMARY KEY);\r\n";
        String canonical = SchemaScriptLoader.canonicalize("\uFEFF" + crlf);
        assertEquals(canonical, SchemaScriptLoader.canonicalize(canonical), "规范化必须幂等");
        assertFalse(canonical.contains("\r"), "规范化后不能残留回车");
        assertFalse(canonical.startsWith("\uFEFF"), "规范化后不能残留 BOM");
        assertEquals(loader.checksum("\uFEFF" + crlf), loader.checksum(canonical),
                "指纹必须在 BOM/换行符差异下不变");
        assertTrue(loader.matchesRegistered(rawSha256(crlf), crlf), "旧口径指纹必须被接受");
        assertFalse(loader.matchesRegistered("deadbeef", crlf), "乱写的指纹不能被接受");
        assertFalse(loader.matchesRegistered(null, crlf), "空指纹不能被接受");
        assertEquals(3, loader.acceptedChecksums("-- a\n-- b\n").size(),
                "无 BOM 的两行脚本应给出三个不同口径的指纹");
    }

    @Test
    @DisplayName("已登记脚本被改动（版本号没升）→ 指纹不符，拒绝启动")
    void changedScriptWithoutVersionBumpIsRejected() {
        H2TestDatabase database = newDatabase("changed");
        SchemaScript baseline = baselineScript();
        assertEquals(1, new H2SchemaInitializer().initialize(database, List.of(baseline)));

        String changedContent = baseline.content() + "\n-- 偷偷改一行\n";
        SchemaScript changed = new SchemaScript(1, baseline.filename(), changedContent,
                loader.checksum(changedContent));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new H2SchemaInitializer().initialize(database, List.of(changed)));
        assertTrue(failure.getMessage().contains("已被修改"),
                "必须明确说脚本被改过，实际=" + failure.getMessage());
    }

    @Test
    @DisplayName("脚本缺一张业务表 → 期望清单校验失败、不登记版本；补齐脚本后重跑成功")
    void missingExpectedTableFailsAndStaysRecoverable() {
        H2TestDatabase database = newDatabase("missing");
        SchemaScript baseline = baselineScript();
        String broken = baseline.content().replaceAll(
                "(?s)CREATE TABLE IF NOT EXISTS chat_turn \\(.*?\\n\\);", "");
        assertTrue(broken.length() < baseline.content().length(), "变异必须真的删掉了一段");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new H2SchemaInitializer().initialize(database,
                        List.of(new SchemaScript(1, baseline.filename(), broken, loader.checksum(broken)))));
        assertTrue(failure.getMessage().contains("chat_turn"),
                "必须点名缺失的表，实际=" + failure.getMessage());
        assertEquals("0", database.queryString("SELECT COUNT(*) FROM schema_version"),
                "期望表清单没过就绝不能登记版本");

        // 可重入：拿完整脚本再跑一次，缺的表被补齐，版本登记成功。
        assertEquals(loader.load(H2Storage.SCHEMA_LOCATION).size(), new H2SchemaInitializer().initialize(database),
                "半建状态必须能靠重跑幂等脚本补齐");
        assertEquals("1", database.queryString(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'CHAT_TURN'"));
    }

    @Test
    @DisplayName("半建状态（部分表已存在）→ 幂等脚本照常补齐，不报错")
    void partialSchemaIsCompletedOnRerun() {
        H2TestDatabase database = newDatabase("partial");
        SchemaScript baseline = baselineScript();
        String chatTurnTable = loader.splitStatements(baseline).stream()
                .filter(statement -> statement.contains("CREATE TABLE IF NOT EXISTS chat_turn "))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("基线里找不到 chat_turn 建表语句"));
        database.execute(chatTurnTable);

        assertEquals(loader.load(H2Storage.SCHEMA_LOCATION).size(), new H2SchemaInitializer().initialize(database),
                "已有部分表时仍必须执行脚本（幂等）");
        assertEquals(String.valueOf(H2SchemaInitializer.expectedTables().size()),
                database.queryString("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES"
                        + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME <> 'SCHEMA_VERSION'"));
    }

    @Test
    @DisplayName("破坏性语句（DROP TABLE）→ 直接拒绝，不执行任何一条")
    void destructiveScriptIsRejected() {
        H2TestDatabase database = newDatabase("destructive");
        String content = "DROP TABLE mcp;\n";
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new H2SchemaInitializer().initialize(database,
                        List.of(new SchemaScript(1, "V1__destructive.sql", content, loader.checksum(content)))));
        assertTrue(failure.getMessage().contains("破坏性"),
                "必须说明命中了破坏性语句，实际=" + failure.getMessage());
    }

    @Test
    @DisplayName("脚本含 UTF-8 BOM 且首行为注释时能正常剥除 BOM 并切分执行，不报语法错误")
    void scriptWithUtf8BomAndLeadingCommentIsHandledSafely() {
        String content = "\uFEFF-- 首行注释\nCREATE TABLE IF NOT EXISTS mcp (id VARCHAR(36) PRIMARY KEY);\n";
        SchemaScript script = new SchemaScript(1, "V1__bom.sql", content, loader.checksum(content));
        List<String> statements = loader.splitStatements(script);
        assertEquals(1, statements.size());
        assertTrue(statements.get(0).startsWith("CREATE TABLE IF NOT EXISTS mcp"));
        assertFalse(statements.get(0).contains("\uFEFF"));
    }

    @Test
    @DisplayName("把 SQLite 的 AUTOINCREMENT 抄进 H2 脚本 → 拒绝执行并点名写法")
    void sqliteOnlySyntaxIsRejected() {
        H2TestDatabase database = newDatabase("autoincrement");
        String content = "CREATE TABLE IF NOT EXISTS t_auto (id INTEGER PRIMARY KEY AUTOINCREMENT);\n";
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new H2SchemaInitializer().initialize(database,
                        List.of(new SchemaScript(1, "V1__auto.sql", content, loader.checksum(content)))));
        assertTrue(failure.getMessage().contains("AUTOINCREMENT"),
                "必须点名不支持的写法，实际=" + failure.getMessage());
    }

    @Test
    @DisplayName("退休脚本：JSON 化的配置表在基线建完后被删除，其余表照旧")
    void retiredConfigTablesAreGoneAfterInitialization() {
        H2TestDatabase database = newDatabase("retired");
        new H2SchemaInitializer().initialize(database);

        for (String table : H2SchemaInitializer.retiredTables()) {
            assertEquals("0", database.queryString("SELECT COUNT(1) FROM INFORMATION_SCHEMA.TABLES"
                            + " WHERE TABLE_SCHEMA = 'PUBLIC' AND UPPER(TABLE_NAME) = '"
                            + table.toUpperCase(Locale.ROOT) + "'"),
                    "配置已转 JSON 文件存储，表必须退场: " + table);
        }
        assertEquals("1", database.queryString("SELECT COUNT(1) FROM INFORMATION_SCHEMA.TABLES"
                        + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'TASK'"),
                "未退休的表必须照旧存在");
    }

    @Test
    @DisplayName("初始化器内置的期望表清单与全部脚本声明的表集合完全一致（防两处漂移）")
    void expectedTablesMatchTheScript() {
        Pattern createTable = Pattern.compile(
                "CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?(\\w+)", Pattern.CASE_INSENSITIVE);
        Set<String> declared = new LinkedHashSet<>();
        for (SchemaScript script : loader.load(H2Storage.SCHEMA_LOCATION)) {
            Matcher matcher = createTable.matcher(script.content());
            while (matcher.find()) {
                declared.add(matcher.group(1).toLowerCase(Locale.ROOT));
            }
        }
        // 退休表在基线里仍有建表声明，但它们最终不该存在，所以口径要扣掉。
        declared.removeAll(H2SchemaInitializer.retiredTables());
        assertEquals(declared, new LinkedHashSet<>(H2SchemaInitializer.expectedTables()),
                "期望表清单必须与 db/h2 全部版本脚本声明的表集合一致（扣除已退休的表）");
    }

    @Test
    @DisplayName("脚本按版本号升序执行，且重复版本号必须拒绝（classpath 返回顺序不在契约内）")
    void scriptsAreOrderedByVersionAndDuplicatesRejected() {
        SchemaScript first = new SchemaScript(1, "V1__a.sql", "-- a\n", loader.checksum("-- a\n"));
        SchemaScript second = new SchemaScript(2, "V2__b.sql", "-- b\n", loader.checksum("-- b\n"));
        SchemaScript third = new SchemaScript(10, "V10__c.sql", "-- c\n", loader.checksum("-- c\n"));

        assertEquals(List.of(1, 2, 10),
                loader.orderByVersion(List.of(third, first, second)).stream()
                        .map(SchemaScript::version).toList(),
                "版本号必须升序，10 要排在 2 之后（不能按字符串排）");
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> loader.orderByVersion(List.of(first, first)));
        assertTrue(failure.getMessage().contains("版本号重复"), "必须点名重复，实际=" + failure.getMessage());
        assertEquals(List.of(1, 2), loader.load(H2Storage.SCHEMA_LOCATION).stream()
                .map(SchemaScript::version).toList().subList(0, 2), "真实脚本集也必须是从 1 开始升序");
    }

    /** 旧口径指纹：直接对给定字符串的 UTF-8 字节取 SHA-256（不经任何规范化）。 */
    private static String rawSha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16));
                hex.append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }

    /** 临时库：只开文件不建表，建库交给被测的初始化器。 */
    private H2TestDatabase newDatabase(String prefix) {
        H2TestDatabase database = H2TestDatabase.createWithoutSchema(prefix);
        databases.add(database);
        return database;
    }

    /** V1 基线单独用于指纹和半建状态检查，后续迁移由完整初始化验证。 */
    private SchemaScript baselineScript() {
        List<SchemaScript> scripts = loader.load(H2Storage.SCHEMA_LOCATION);
        return scripts.stream().filter(script -> script.version() == 1).findFirst().orElseThrow();
    }
}
