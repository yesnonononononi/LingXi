package com.summit.lx.team.infrastructure.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.summit.ddd.infrastructure.repository.file.AtomicFileWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;

/**
 * {@code teams.json} 的存储格式收敛：把历史记录改写成当前 PO 认识的结构。
 *
 * <p><b>为什么必须落在文件里、而不是读侧兼容</b>：当前 {@code TeamPO} 已不认识 {@code agentIds} /
 * {@code status}，Jackson 遇到未知键会直接让整份团队配置读不出来。所以先改写文件，仓储才能读。</p>
 *
 * <p>三项改写，一次做全：</p>
 * <ul>
 *   <li>{@code agentIds} 逗号串 → {@code teamAgents} 关联记录（责任留空，等用户在团队里补）；</li>
 *   <li>删掉已退休的 {@code status} 列；</li>
 *   <li>修掉坏时间戳：历史数据把 epoch 毫秒当秒写成了 {@code +58738-09-12T…} 这种天文年份。
 *       值本身是可救的 —— 该 Instant 的 epoch 秒按毫秒读回来就是原始时刻；读回来仍不合理（或
 *       根本解析不出）才落到迁移时刻。</li>
 * </ul>
 *
 * <p><b>幂等</b>：判据就是「记录里还有没有 legacy 键 / 时间戳是否合理」，改写后再跑一遍判定为无事可做。
 * 迁移失败直接抛出 —— 文件读不出来时应用起不来，比带病启动后再在界面上空团队更诚实。</p>
 */
final class TeamConfigMigration {

    private static final String LEGACY_AGENT_IDS = "agentIds";
    private static final String FIELD_TEAM_AGENTS = "teamAgents";
    private static final String FIELD_AGENT_ID = "agentId";
    private static final String RETIRED_STATUS = "status";
    private static final String FIELD_CREATE_TIME = "createTime";
    private static final String FIELD_UPDATE_TIME = "updateTime";

    /** 合理时间戳的年份区间：区间外一律判为坏值（正常团队配置不会早于 2000 也不会晚于 3000）。 */
    private static final int SANE_MIN_YEAR = 2000;
    private static final int SANE_MAX_YEAR = 3000;

    private final Path path;
    private final ObjectMapper mapper = new ObjectMapper();

    TeamConfigMigration(Path path) {
        this.path = path;
    }

    /** 文件不存在（首次使用）或无需改写时什么都不做。 */
    void migrateIfNeeded() {
        if (!Files.isRegularFile(path)) {
            return;
        }
        try {
            JsonNode root = mapper.readTree(Files.readString(path, StandardCharsets.UTF_8));
            if (root == null || !root.isArray()) {
                return;
            }
            Instant now = Instant.now();
            boolean changed = false;
            for (JsonNode record : root) {
                if (record.isObject()) {
                    changed |= migrateRecord((ObjectNode) record, now);
                }
            }
            if (changed) {
                AtomicFileWriter.write(path, temporary ->
                        mapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), root));
            }
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException(
                    "团队配置格式迁移失败，请先备份 " + path + " 后再排查（文件未被改动）", failure);
        }
    }

    private boolean migrateRecord(ObjectNode record, Instant now) {
        boolean changed = false;
        if (record.has(LEGACY_AGENT_IDS)) {
            if (!record.hasNonNull(FIELD_TEAM_AGENTS)) {
                record.set(FIELD_TEAM_AGENTS, legacyMembers(record.get(LEGACY_AGENT_IDS)));
            }
            record.remove(LEGACY_AGENT_IDS);
            changed = true;
        }
        if (record.has(RETIRED_STATUS)) {
            record.remove(RETIRED_STATUS);
            changed = true;
        }
        changed |= fixTimestamp(record, FIELD_CREATE_TIME, now);
        changed |= fixTimestamp(record, FIELD_UPDATE_TIME, now);
        return changed;
    }

    /** 逗号分隔 id 串 → 关联记录数组；空白与重复 id 直接丢弃，解析不出的内容让迁移失败而不是静默少人。 */
    private ArrayNode legacyMembers(JsonNode legacy) {
        ArrayNode members = mapper.createArrayNode();
        if (legacy == null || legacy.isNull()) {
            return members;
        }
        if (!legacy.isTextual()) {
            throw new IllegalArgumentException(
                    LEGACY_AGENT_IDS + " 应为逗号分隔的 id 字符串，实际是 " + legacy.getNodeType());
        }
        Set<Long> seen = new HashSet<>();
        for (String part : legacy.asText().split(",")) {
            String id = part.trim();
            if (id.isEmpty()) {
                continue;
            }
            long agentId = Long.parseLong(id);
            if (!seen.add(agentId)) {
                continue;
            }
            members.addObject().put(FIELD_AGENT_ID, agentId);
        }
        return members;
    }

    private boolean fixTimestamp(ObjectNode record, String field, Instant now) {
        Instant parsed = parseInstant(record.get(field));
        if (isSane(parsed)) {
            return false;
        }
        Instant recovered = parsed == null ? null : recover(parsed);
        record.put(field, (recovered == null ? now : recovered).toString());
        return true;
    }

    private static Instant parseInstant(JsonNode value) {
        if (value == null || value.isNull() || !value.isTextual()) {
            return null;
        }
        try {
            return Instant.parse(value.asText());
        } catch (RuntimeException unparseable) {
            return null;
        }
    }

    /** 毫秒被当成秒写入后的还原：把该 Instant 的 epoch 秒当毫秒读。 */
    private static Instant recover(Instant corrupted) {
        Instant decoded = Instant.ofEpochMilli(corrupted.getEpochSecond());
        return isSane(decoded) ? decoded : null;
    }

    private static boolean isSane(Instant instant) {
        if (instant == null) {
            return false;
        }
        int year = instant.atZone(ZoneOffset.UTC).getYear();
        return year >= SANE_MIN_YEAR && year <= SANE_MAX_YEAR;
    }
}
