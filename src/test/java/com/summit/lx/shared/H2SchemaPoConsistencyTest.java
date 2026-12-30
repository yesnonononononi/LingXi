package com.summit.lx.shared;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.shared.config.H2SchemaInitializer;
import com.summit.lx.shared.persistence.schema.SchemaScript;
import com.summit.lx.shared.support.H2TestDatabase;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * H2 基线 DDL 的结构守卫：与 PO 对齐、大文本必须是真 CLOB、时间必须是 TIMESTAMP(3)、
 * 唯一索引名字与列序、生成列与 identity。
 *
 * <p><b>这条用例是「变异必须能变红」的门槛</b>：把附录 A.2 里任何一列从 {@code CLOB} 改回
 * {@code TEXT}/{@code VARCHAR}，或把 {@code context_ratio} 改回 {@code NUMERIC(6,4)}，
 * 这里的断言都会失败 —— 因为 H2 的 {@code TEXT} 其实是
 * {@code CHARACTER VARYING(1000000000)}（10 亿字符的 VARCHAR），正是旧 OOM 事故的根因。</p>
 */
class H2SchemaPoConsistencyTest {

    /** 全部持久化 PO；新增 PO 必须登记到这里，否则本守卫覆盖不到它。 */
    private static final List<Class<?>> PO_CLASSES = List.of(
            SessionPO.class,
            com.summit.lx.session.infrastructure.persistence.po.SessionMessagePO.class,
            com.summit.lx.session.infrastructure.persistence.po.SessionUserTextPO.class,
            com.summit.lx.session.infrastructure.persistence.po.SessionContextPO.class,
            com.summit.lx.toolcall.infrastructure.persistence.po.ToolCallPO.class,
            com.summit.lx.execution.infrastructure.persistence.po.ExecutionPO.class,
            com.summit.lx.execution.infrastructure.persistence.po.ExecutionResumeTaskPO.class,
            com.summit.lx.execution.infrastructure.persistence.po.RuntimeConfigRevisionPO.class,
            com.summit.lx.turn.infrastructure.persistence.po.ChatTurnPO.class,
            com.summit.lx.email.infrastructure.persistence.po.EmailPO.class,
            com.summit.lx.email.infrastructure.persistence.po.EmailMessagePO.class,
            com.summit.lx.email.infrastructure.persistence.po.EmailMessageReceiptPO.class,
            com.summit.lx.task.infrastructure.persistence.po.TaskPO.class,
            com.summit.lx.checklist.infrastructure.persistence.po.ChecklistPO.class,
            com.summit.lx.checklist.infrastructure.persistence.po.ChecklistStepPO.class,
            com.summit.lx.session.infrastructure.persistence.po.SessionTokenAuditPO.class,
            com.summit.lx.session.infrastructure.persistence.po.SessionTokenAuditItemPO.class,
            com.summit.lx.workflow.infrastructure.tools.file.record.persistence.FileRecordPO.class,
            com.summit.lx.stats.infrastructure.persistence.po.TokenUsageLedgerPO.class,
            com.summit.lx.stats.infrastructure.persistence.po.TokenUsageSummaryPO.class,
            com.summit.lx.goal.infrastructure.persistence.po.SessionGoalPO.class,
            com.summit.lx.workflow.infrastructure.persistence.po.ScheduledTaskPO.class,
            // 远程接入设备台账（V47）：鉴权判据面，列名与类型必须与基线脚本一致。
            com.summit.lx.remote.infrastructure.persistence.po.RemoteDevicePO.class,
            // 外部 ACP 远端会话绑定（V75）：续接原远端会话的指针。
            com.summit.lx.acp.infrastructure.AcpRemoteSessionPO.class);

    /** 附录 A.2 的大文本列清单（逐列核对，缺一即错）。 */
    private static final List<String> LARGE_TEXT_COLUMNS = List.of(
            "session_context.content",
            "session_token_audit.framework_document",
            "session_message.content",
            "session_message.attachments",
            "session_message.input_schemas",
            "tool_call.content",
            "tool_call.raw_input",
            "tool_call.raw_output",
            "tool_call.meta_data",
            "runtime_config_revision.payload",
            "task.command_text",
            "task.intention",
            "task.output",
            "email_message.content",
            "checklist_step.content",
            "execution_resume_task.error_reason",
            "chat_turn.error_reason",
            // 轮次提示（V76）：单独一列承载面向用户的提示正文，可能成段、不能进有界 VARCHAR。
            "chat_turn.notice",
            "file_record.diff",
            // 指令预测（V15）：预测正文可长可短，按大文本存，别让模型输出挤进有界 VARCHAR。
            "instruction_predict.next_instruction",
            // 待发送队列（V23）：排队正文与附件清单都无上界，只能进 CLOB。
            "pending_task.input_text",
            "pending_task.attachments",
            "pending_task.input_schemas",
            // Token 累计快照（V25）：JSON 正文按大文本存，避免 H2 把 TEXT 变成十亿字符 VARCHAR。
            "token_usage_summary.payload",
            // Agent 定时任务（V38）：指令正文与图片附件清单按大文本存。
            "scheduled_task.input_text",
            "scheduled_task.attachments");

    /** 自增主键表（PO 侧 {@code IdType.AUTO}）；其余表主键由应用生成。转 JSON 的配置表已随 V44、V45 退休。 */
    private static final Set<String> IDENTITY_TABLES = Set.of(
            "session", "execution",
            "execution_resume_task", "session_token_audit_item",
            // 指令预测（V15）：一轮一条，行只插入不更新。
            "instruction_predict",
            // 外部 ACP 远端会话绑定（V75）：一个 (会话, 节点) 至多一行。
            "acp_remote_session");

    private static final Pattern CREATE_TABLE = Pattern.compile(
            "CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?(\\w+)\\s*\\(([\\s\\S]*?)\\n\\);",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern UNIQUE_INDEX = Pattern.compile(
            "CREATE\\s+UNIQUE\\s+INDEX\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?(\\w+)\\s+ON\\s+(\\w+)\\s*\\(([^)]*)\\)",
            Pattern.CASE_INSENSITIVE);

    /** 表级约束行：首词是这些关键字时整行跳过，否则 CHECKLIST_ID 会被当成 CHECK。 */
    private static final Pattern TABLE_CONSTRAINT = Pattern.compile(
            "^(PRIMARY|UNIQUE|KEY|INDEX|CONSTRAINT|FOREIGN|CHECK)\\b", Pattern.CASE_INSENSITIVE);

    private final List<H2TestDatabase> databases = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (H2TestDatabase database : databases) {
            database.shutdown();
        }
        databases.clear();
    }

    @Test
    @DisplayName("PO 字段 ⊆ H2 基线列；基线声明的表集合 = 初始化器期望清单")
    void everyPoFieldExistsInH2Schema() throws IOException {
        Map<String, Set<String>> ddl = loadSchema();
        // 退休表在基线里仍有建表声明（历史 ALTER 依赖），但最终不该存在，口径上必须先剔除。
        Set<String> surviving = new LinkedHashSet<>(ddl.keySet());
        surviving.removeAll(H2SchemaInitializer.retiredTables());
        assertEquals(new LinkedHashSet<>(H2SchemaInitializer.expectedTables()), surviving,
                "初始化器的期望表清单必须与基线脚本一致（扣除已退休的表）");

        List<String> violations = new ArrayList<>();
        for (Class<?> po : PO_CLASSES) {
            String table = tableNameOf(po);
            Set<String> columns = ddl.get(table);
            if (columns == null) {
                violations.add(po.getSimpleName() + " -> 表 `" + table + "` 在 H2 基线里不存在");
                continue;
            }
            for (Map.Entry<String, String> entry : persistentColumns(po).entrySet()) {
                if (!columns.contains(entry.getValue().toLowerCase(Locale.ROOT))) {
                    violations.add(po.getSimpleName() + " 的字段 `" + entry.getKey()
                            + "`(映射列 `" + entry.getValue() + "`) 在表 `" + table + "` 中无对应列");
                }
            }
        }
        if (!violations.isEmpty()) {
            fail("发现 " + violations.size() + " 个 PO↔H2 DDL 不一致（db/h2 脚本是 H2 侧唯一事实来源）:\n  - "
                    + String.join("\n  - ", violations));
        }
    }

    @Test
    @DisplayName("大文本列在真实 H2 库上必须是 CHARACTER LARGE OBJECT（TEXT/裸 VARCHAR 会退化成 10 亿字符 VARCHAR）")
    void largeTextColumnsAreRealClob() {
        H2TestDatabase database = newDatabase("clob");
        Set<String> actual = new LinkedHashSet<>(database.queryColumn(
                "SELECT LOWER(TABLE_NAME) || '.' || LOWER(COLUMN_NAME) FROM INFORMATION_SCHEMA.COLUMNS"
                        + " WHERE TABLE_SCHEMA = 'PUBLIC' AND DATA_TYPE = 'CHARACTER LARGE OBJECT'"
                        + " ORDER BY TABLE_NAME, COLUMN_NAME"));
        assertEquals(new LinkedHashSet<>(LARGE_TEXT_COLUMNS), actual,
                "CLOB 列集合必须与附录 A.2 完全一致（少一列=大文本会进内存 VARCHAR，多一列=有界列被误当大文本）");
    }

    @Test
    @DisplayName("自动时间列：touch 表必须带 ON UPDATE，checklist/checklist_step 不带（与 SQLite 无触发器一致）")
    void automaticTouchColumnsMatchSqliteTriggers() {
        H2TestDatabase database = newDatabase("on-update");
        List<String> missing = database.queryColumn(
                "SELECT TABLE_NAME || '.' || COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS"
                        + " WHERE TABLE_SCHEMA = 'PUBLIC'"
                        + " AND COLUMN_NAME IN ('UPDATE_TIME', 'UPDATED_AT', 'UPDATE_AT')"
                        + " AND COLUMN_ON_UPDATE IS NULL ORDER BY TABLE_NAME, COLUMN_NAME");
        assertEquals(List.of("ACP_REMOTE_SESSION.UPDATED_AT", "CHECKLIST.UPDATE_AT", "CHECKLIST_STEP.UPDATE_AT",
                        "INSTRUCTION_PREDICT.UPDATE_TIME"), missing,
                "只有 checklist/checklist_step 的 update_at 由仓储显式写（SQLite 侧也没有触发器），"
                        + "instruction_predict.update_time（行只插入不更新、没有 touch 语义），"
                        + "以及 acp_remote_session.updated_at（V75 发布后改不得，由仓储保存时显式写入），其余必须带 ON UPDATE");

        // 原 SQLite 侧 17 张 touch 表 + pending_task（V23）+ token_usage_ledger / token_usage_summary（V25）
        // + session_goal（V26）+ scheduled_task（V38）；再减去转 JSON 后退休的表（V44 四张 + V45 三张）。
        assertEquals("15", database.queryString(
                        "SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC'"
                                + " AND COLUMN_NAME IN ('UPDATE_TIME', 'UPDATED_AT', 'UPDATE_AT')"
                                + " AND CAST(COLUMN_ON_UPDATE AS VARCHAR) = 'CURRENT_TIMESTAMP'"),
                "带 touch 语义的表必须有等价的 ON UPDATE（少一张就是「H2 上时间不前进」）");
    }

    @Test
    @DisplayName("时间列一律 TIMESTAMP(3)；context_ratio 必须 DOUBLE PRECISION")
    void timeAndRatioColumnTypesAreFixed() {
        H2TestDatabase database = newDatabase("types");
        List<String> badTimeColumns = database.queryColumn(
                "SELECT TABLE_NAME || '.' || COLUMN_NAME || ':' || DATA_TYPE || '('"
                        + " || COALESCE(CAST(DATETIME_PRECISION AS VARCHAR), 'null') || ')'"
                        + " FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC'"
                        + " AND (COLUMN_NAME LIKE '%\\_TIME' ESCAPE '\\' OR COLUMN_NAME LIKE '%\\_AT' ESCAPE '\\')"
                        + " AND (DATA_TYPE <> 'TIMESTAMP' OR DATETIME_PRECISION <> 3)");
        assertTrue(badTimeColumns.isEmpty(),
                "所有时间列必须是 TIMESTAMP(3)（毫秒、UTC 墙钟），不符的列=" + badTimeColumns);

        assertEquals("DOUBLE PRECISION", database.queryString(
                        "SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS"
                                + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SESSION'"
                                + " AND COLUMN_NAME = 'CONTEXT_RATIO'"),
                "context_ratio 必须是 DOUBLE PRECISION：裸 NUMERIC 会退化成整数，NUMERIC(6,4) 会把真实占比截断");
    }

    @Test
    @DisplayName("PO 布尔字段在真实 H2 库上必须对应 BOOLEAN 列（防止 DDL 重编译触发 90110 类型不可比）")
    void booleanPoFieldsMapToBooleanColumns() {
        H2TestDatabase database = newDatabase("boolean-columns");
        Map<String, String> columnTypes = new LinkedHashMap<>();
        for (String row : database.queryColumn(
                "SELECT LOWER(TABLE_NAME) || '.' || LOWER(COLUMN_NAME) || '=' || DATA_TYPE"
                        + " FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC'")) {
            int separator = row.indexOf('=');
            columnTypes.put(row.substring(0, separator), row.substring(separator + 1));
        }

        List<String> violations = new ArrayList<>();
        for (Class<?> po : PO_CLASSES) {
            String table = tableNameOf(po);
            Map<String, String> columns = persistentColumns(po);
            for (Field field : po.getDeclaredFields()) {
                Class<?> type = field.getType();
                if (type != Boolean.class && type != boolean.class) {
                    continue;
                }
                String column = columns.get(field.getName());
                if (column == null) {
                    continue;
                }
                String key = table + "." + column.toLowerCase(Locale.ROOT);
                String dataType = columnTypes.get(key);
                if (!"BOOLEAN".equals(dataType)) {
                    violations.add(po.getSimpleName() + "." + field.getName()
                            + " -> " + key + " 实际列类型为 " + dataType);
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "PO 布尔字段必须落在 H2 BOOLEAN 列上（INTEGER 列会在 DDL 重编译时触发 90110），不符项=" + violations);
    }

    @Test
    @DisplayName("context_ratio 走 PO + Mapper 往返：0.09512015503875969 逐字不变（NUMERIC(6,4) 会截成 0.0951）")
    void contextRatioSurvivesPoRoundTripWithoutTruncation() {
        H2TestDatabase database = newDatabase("ratio");
        BigDecimal ratio = new BigDecimal("0.09512015503875969");
        long sessionId;
        try (SqlSession session = sessionFactory(database).openSession(true)) {
            SessionMapper mapper = session.getMapper(SessionMapper.class);
            SessionPO po = SessionPO.builder()
                    .name("ratio-round-trip")
                    .contextRatio(ratio)
                    .build();
            assertEquals(1, mapper.insert(po), "写入会话行必须成功");
            sessionId = po.getId();
            SessionPO loaded = mapper.selectById(sessionId);
            assertEquals(ratio.toPlainString(), loaded.getContextRatio().toPlainString(),
                    "经 PO 读回的占比必须逐字等于写入值（等于 0.0951 就说明列是定点数）");
            assertEquals(ratio.doubleValue(), loaded.getContextRatio().doubleValue(), 0.0d,
                    "值必须与领域模型的 double 完全一致");
        }
    }

    @Test
    @DisplayName("唯一索引（名字 + 列序）与基线脚本一致；生成列与 identity 形态固定")
    void uniqueIndexesAndGeneratedColumnsAreFixed() throws IOException {
        H2TestDatabase database = newDatabase("indexes");
        Map<String, List<String>> expected = uniqueIndexesOfScript();
        assertTrue(expected.size() >= 10, "基线里的唯一索引数量异常: " + expected.keySet());
        for (Map.Entry<String, List<String>> entry : expected.entrySet()) {
            List<String> actual = database.queryColumn(
                    "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.INDEX_COLUMNS WHERE UPPER(INDEX_NAME) = '"
                            + entry.getKey() + "' ORDER BY ORDINAL_POSITION");
            assertEquals(entry.getValue(), actual,
                    "唯一索引 " + entry.getKey() + " 的列序必须与脚本一致（顺序变了唯一性语义就变了）");
        }

        assertEquals("ALWAYS", database.queryString(
                        "SELECT IS_GENERATED FROM INFORMATION_SCHEMA.COLUMNS"
                                + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'CHECKLIST'"
                                + " AND COLUMN_NAME = 'ACTIVE_SESSION_KEY'"),
                "active_session_key 必须是生成列（「每会话至多一份活动清单」由它在库侧保证）");

        Set<String> identityTables = new LinkedHashSet<>(database.queryColumn(
                "SELECT LOWER(TABLE_NAME) FROM INFORMATION_SCHEMA.COLUMNS"
                        + " WHERE TABLE_SCHEMA = 'PUBLIC' AND COLUMN_NAME = 'ID' AND IS_IDENTITY = 'YES'"
                        + " ORDER BY TABLE_NAME"));
        assertEquals(IDENTITY_TABLES, identityTables,
                "自增表集合必须与 PO 的 IdType.AUTO 完全一致");

        // 归因漂移列（U5）：可空 INTEGER，恒等式 3 成立时该差在库内恒为 0，只能靠采集时落库。
        assertEquals("INTEGER", database.queryString(
                        "SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS"
                                + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SESSION_TOKEN_AUDIT'"
                                + " AND COLUMN_NAME = 'TOOL_GROUPING_DRIFT'"),
                "tool_grouping_drift 必须是 INTEGER（诊断值有符号，不能用无符号类型）");
        assertEquals("YES", database.queryString(
                        "SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS"
                                + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SESSION_TOKEN_AUDIT'"
                                + " AND COLUMN_NAME = 'TOOL_GROUPING_DRIFT'"),
                "tool_grouping_drift 必须可空：失败态与大文本升级前的历史行都没有该值");

        // 工具定义两项（框架 e9c6ec6）：可空 INTEGER —— NULL 表示「框架没给」，
        // 用 NOT NULL DEFAULT 0 会把未知伪装成「确实 0 token」，前端会画出一条假柱子。
        for (String column : new String[] {"TOOL_DEFINITION_TOKENS", "MCP_TOOL_DEFINITION_TOKENS"}) {
            assertEquals("INTEGER", database.queryString(
                            "SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS"
                                    + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SESSION_TOKEN_AUDIT'"
                                    + " AND COLUMN_NAME = '" + column + "'"),
                    column + " 必须是 INTEGER（token 计数，且要能与 NULL 区分）");
            assertEquals("YES", database.queryString(
                            "SELECT IS_NULLABLE FROM INFORMATION_SCHEMA.COLUMNS"
                                    + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SESSION_TOKEN_AUDIT'"
                                    + " AND COLUMN_NAME = '" + column + "'"),
                    column + " 必须可空：未知就是 NULL，不能用 0 冒充");
        }
    }

    /** 开一个已建库、类型处理器走生产代码（{@code MyBatisTypeHandlers.registerAll(config, H2)}）的会话工厂。 */
    private SqlSessionFactory sessionFactory(H2TestDatabase database) {
        return database.sessionFactory(SessionMapper.class);
    }

    private H2TestDatabase newDatabase(String prefix) {
        H2TestDatabase database = H2TestDatabase.create(prefix);
        databases.add(database);
        return database;
    }

    /**
     * 从全量脚本（按版本顺序）里推导唯一索引 → 列序（去掉 DESC 之类的排序修饰）；已退休的表不再产生索引期望。
     *
     * <p>按文本顺序同时应用 {@code CREATE UNIQUE INDEX} 与 {@code DROP INDEX}：脚本集是增量叠加的，
     * 后续迁移撤掉的索引在最终库里也不存在，只看 CREATE 会把「有意撤掉」当成残缺。</p>
     */
    private Map<String, List<String>> uniqueIndexesOfScript() throws IOException {
        Pattern drop = Pattern.compile("DROP\\s+INDEX\\s+(?:IF\\s+EXISTS\\s+)?(\\w+)", Pattern.CASE_INSENSITIVE);
        Pattern any = Pattern.compile(UNIQUE_INDEX.pattern() + "|" + drop.pattern(), Pattern.CASE_INSENSITIVE);
        Map<String, List<String>> indexes = new LinkedHashMap<>();
        for (SchemaScript script : new H2SchemaInitializer().loadScripts()) {
            Matcher matcher = any.matcher(script.content());
            while (matcher.find()) {
                if (matcher.group(1) == null) {
                    indexes.remove(matcher.group(4).toUpperCase(Locale.ROOT));
                    continue;
                }
                if (H2SchemaInitializer.retiredTables().contains(matcher.group(2).toLowerCase(Locale.ROOT))) {
                    continue;
                }
                List<String> columns = new ArrayList<>();
                for (String raw : matcher.group(3).split(",")) {
                    columns.add(raw.strip().split("\\s+")[0].toUpperCase(Locale.ROOT));
                }
                indexes.put(matcher.group(1).toUpperCase(Locale.ROOT), columns);
            }
        }
        return indexes;
    }

    /** 按版本合并建表与补列脚本，核对最终结构。 */
    private static Map<String, Set<String>> loadSchema() throws IOException {
        Map<String, Set<String>> tables = new LinkedHashMap<>();
        Pattern addColumn = Pattern.compile("ALTER\\s+TABLE\\s+(\\w+)\\s+ADD\\s+COLUMN\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?(\\w+)", Pattern.CASE_INSENSITIVE);
        for (SchemaScript script : new H2SchemaInitializer().loadScripts()) {
            Matcher matcher = CREATE_TABLE.matcher(script.content());
            while (matcher.find()) {
                tables.put(matcher.group(1).toLowerCase(Locale.ROOT), parseColumns(matcher.group(2)));
            }
            Matcher added = addColumn.matcher(script.content());
            while (added.find()) {
                Set<String> columns = tables.get(added.group(1).toLowerCase(Locale.ROOT));
                assertTrue(columns != null, "补列脚本引用的表必须存在");
                columns.add(added.group(2).toLowerCase(Locale.ROOT));
            }
        }
        assertTrue(tables.size() >= 20, "基线应至少解析出 20 张表，实际=" + tables.keySet());
        return tables;
    }

    private static Set<String> parseColumns(String body) {
        Set<String> columns = new LinkedHashSet<>();
        for (String rawLine : body.split("\n")) {
            String line = rawLine.strip();
            if (line.isEmpty() || line.startsWith("--")) {
                continue;
            }
            if (line.startsWith("(") || TABLE_CONSTRAINT.matcher(line.toUpperCase(Locale.ROOT)).find()) {
                continue;
            }
            String name = line.split("[\\s(]+", 2)[0].replace("`", "").trim();
            if (!name.isEmpty()) {
                columns.add(name.toLowerCase(Locale.ROOT));
            }
        }
        return columns;
    }

    private static Map<String, String> persistentColumns(Class<?> poClass) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (Field field : poClass.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            if (Modifier.isStatic(modifiers) || Modifier.isTransient(modifiers) || field.isSynthetic()) {
                continue;
            }
            TableField tableField = field.getAnnotation(TableField.class);
            if (tableField != null) {
                if (!tableField.exist()) {
                    continue;
                }
                String explicit = tableField.value();
                if (explicit != null && !explicit.isBlank()) {
                    fields.put(field.getName(), explicit.replace("`", "").trim());
                    continue;
                }
            }
            fields.put(field.getName(), camelToSnake(field.getName()));
        }
        return fields;
    }

    private static String tableNameOf(Class<?> poClass) {
        TableName tableName = poClass.getAnnotation(TableName.class);
        if (tableName != null && !tableName.value().isBlank()) {
            return tableName.value().trim().toLowerCase(Locale.ROOT);
        }
        return camelToSnake(poClass.getSimpleName()).toLowerCase(Locale.ROOT);
    }

    private static String camelToSnake(String camel) {
        StringBuilder builder = new StringBuilder(camel.length() + 4);
        for (int i = 0; i < camel.length(); i++) {
            char c = camel.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) {
                    builder.append('_');
                }
                builder.append(Character.toLowerCase(c));
            } else {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    /** 定位 H2 基线脚本：从 user.dir 逐级向上找 {@code src/main/resources/db/h2}。 */
    private static Path locateScript() throws IOException {
        List<Path> candidates = new ArrayList<>();
        String userDir = System.getProperty("user.dir");
        if (userDir != null && !userDir.isBlank()) {
            Path dir = Paths.get(userDir).toAbsolutePath();
            for (int i = 0; i < 4 && dir != null; i++, dir = dir.getParent()) {
                candidates.add(dir.resolve("src/main/resources/db/h2"));
            }
        }
        candidates.add(Paths.get("src/main/resources/db/h2").toAbsolutePath());
        for (Path candidate : candidates) {
            if (!Files.isDirectory(candidate)) {
                continue;
            }
            try (Stream<Path> paths = Files.list(candidate)) {
                Path script = paths
                        .filter(path -> path.getFileName().toString().equals("V1__schema.sql"))
                        .findFirst()
                        .orElse(null);
                if (script != null) {
                    return script;
                }
            }
        }
        throw new IllegalStateException("未找到 H2 建库脚本，候选目录=" + candidates);
    }
}
