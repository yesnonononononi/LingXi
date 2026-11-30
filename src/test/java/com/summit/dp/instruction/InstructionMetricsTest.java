package com.summit.dp.instruction;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.instruction.api.vo.InstructionMetricsVO;
import com.summit.dp.instruction.application.service.impl.InstructionMetricsServiceImpl;
import com.summit.dp.instruction.application.support.InstructionTextReader;
import com.summit.dp.instruction.domain.model.InstructionSample;
import com.summit.dp.instruction.domain.model.InstructionSimilarity;
import com.summit.dp.instruction.domain.repository.InstructionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 预测度量：比对口径与分桶统计。
 *
 * <p>这两件事共同决定「基线是多少」。口径错了，后面所有关于「加不加上下文」的判断都是错的，
 * 所以比对规则单独钉死在这里，而不是散在服务里随手算。</p>
 */
class InstructionMetricsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final InstructionTextReader READER = new InstructionTextReader(JSON);

    private final InstructionRepository instructionRepository = mock(InstructionRepository.class);
    private final InstructionMetricsServiceImpl service =
            new InstructionMetricsServiceImpl(instructionRepository, READER);

    // ====== 比对口径 ======

    @Test
    @DisplayName("前四个字相同即隐性命中")
    void prefixHitLooksAtFirstFourChars() {
        InstructionSimilarity.Score score = InstructionSimilarity.score("给脚本加个提醒", "给脚本加个提醒吧");
        assertTrue(score.prefixHit());
        // 后半句不同也算命中：这是刻意放宽的弱信号，收紧成整串比对会让隐性命中率凭空下跌。
        assertTrue(InstructionSimilarity.score("给脚本加个提醒", "给脚本加个警告").prefixHit(),
                "前缀口径只看前四个字，不能退化成整句相等");
    }

    @Test
    @DisplayName("标点与空白不算差异：带句号、多空格仍是同一句")
    void punctuationAndWhitespaceAreNoise() {
        InstructionSimilarity.Score score = InstructionSimilarity.score("给脚本加个提醒", " 给脚本，加个提醒。");
        assertTrue(score.prefixHit(), "标点与空白必须先归一化再比对");
        assertEquals(1d, score.similarity(), 1e-9);
    }

    @Test
    @DisplayName("预测比四个字短时，按它的实际长度判定前缀")
    void shortPredictionUsesItsOwnLength() {
        assertTrue(InstructionSimilarity.score("继续", "继续改测试").prefixHit());
        assertFalse(InstructionSimilarity.score("继续", "换个方向").prefixHit());
    }

    @Test
    @DisplayName("不同话题：不命中且相似度明显偏低")
    void differentTopicsMiss() {
        InstructionSimilarity.Score score = InstructionSimilarity.score("给脚本加个提醒", "把主题换成深色");
        assertFalse(score.prefixHit());
        assertTrue(score.similarity() < 0.5, "完全不同的两句相似度必须显著偏低，实际=" + score.similarity());
    }

    @Test
    @DisplayName("任一侧为空：不命中、相似度 0，不抛异常")
    void emptySideScoresZero() {
        assertEquals(new InstructionSimilarity.Score(false, 0d), InstructionSimilarity.score("", "随便"));
        assertEquals(new InstructionSimilarity.Score(false, 0d), InstructionSimilarity.score(null, null));
        assertEquals(1d, InstructionSimilarity.score("同一句", "同一句").similarity(), 1e-9);
    }

    // ====== 分桶统计 ======

    @Test
    @DisplayName("按口径版本分桶：不同版本绝不混算")
    void bucketsAreSeparatedByPromptVersion() {
        when(instructionRepository.recentSamples(anyInt())).thenReturn(List.of(
                sample(1, null, "给脚本加个提醒", "给脚本加个提醒"),
                sample(2, Instant.now(), "补一个单元测试", "补一个单元测试")));

        InstructionMetricsVO metrics = service.snapshot(null).getData();

        assertEquals(2, metrics.buckets().size(), "两个版本必须各出一桶");
        // 倒序：新口径在前
        InstructionMetricsVO.VersionMetricsVO newest = metrics.buckets().get(0);
        InstructionMetricsVO.VersionMetricsVO baseline = metrics.buckets().get(1);
        assertEquals(2, newest.promptVersion());
        assertEquals(1L, newest.total());
        assertEquals(1L, newest.accepted());
        assertEquals(1d, newest.acceptRate(), 1e-9);
        assertEquals(1, baseline.promptVersion());
        assertEquals(0L, baseline.accepted(), "基线桶没有埋点，接受率只能是 0");
    }

    @Test
    @DisplayName("还没有下文的样本只计入 total，不算进 evaluated")
    void samplesWithoutNextUserTextAreNotEvaluated() {
        when(instructionRepository.recentSamples(anyInt())).thenReturn(List.of(
                sample(1, null, "给脚本加个提醒", null),
                sample(1, null, "给脚本加个提醒", "   ")));

        InstructionMetricsVO.VersionMetricsVO bucket = service.snapshot(null).getData().buckets().get(0);

        assertEquals(2L, bucket.total());
        assertEquals(0L, bucket.evaluated(), "没有下文是「尚未评估」，不是「预测错了」");
        assertEquals(0d, bucket.prefixHitRate());
    }

    @Test
    @DisplayName("前缀命中率只看可评估样本：命中的那条能算进去")
    void prefixHitRateCountsMatchedSamples() {
        when(instructionRepository.recentSamples(anyInt())).thenReturn(List.of(
                sample(1, null, "给脚本加个提醒", "给脚本加个提醒吧"),
                sample(1, null, "给脚本加个提醒", "把主题换成深色")));

        InstructionMetricsVO.VersionMetricsVO bucket = service.snapshot(null).getData().buckets().get(0);

        assertEquals(2L, bucket.evaluated());
        assertEquals(1L, bucket.prefixHits());
        assertEquals(0.5d, bucket.prefixHitRate(), 1e-9);
        assertTrue(bucket.avgSimilarity() > 0d && bucket.avgSimilarity() < 1d,
                "一条完全一致、一条完全不同，均值必然落在 (0,1)");
    }

    @Test
    @DisplayName("样本上限：不传取默认 200，超上限按 1000 收敛")
    void sampleLimitIsClamped() {
        when(instructionRepository.recentSamples(anyInt())).thenReturn(List.of());

        assertEquals(200, service.snapshot(null).getData().sampleLimit());
        assertEquals(200, service.snapshot(0).getData().sampleLimit());
        assertEquals(50, service.snapshot(50).getData().sampleLimit());
        assertEquals(1000, service.snapshot(99_999).getData().sampleLimit(),
                "上限必须收口，否则一次诊断查询会把整张表扫出来");
    }

    @Test
    @DisplayName("没有样本时返回空桶列表，不当成错误")
    void emptyStoreYieldsNoBuckets() {
        when(instructionRepository.recentSamples(anyInt())).thenReturn(List.of());

        Result<InstructionMetricsVO> result = service.snapshot(10);

        assertTrue(result.getData().buckets().isEmpty());
    }

    private static InstructionSample sample(int version, Instant acceptedAt, String prediction, String actualText) {
        return new InstructionSample(version, acceptedAt, prediction, payload(actualText));
    }

    /** 无下文（null / 空白）直接返回原样载荷，模拟「最后一轮还没人接」。 */
    private static String payload(String text) {
        if (text == null) {
            return null;
        }
        try {
            return text.isBlank() ? text : JSON.writeValueAsString(UserMessageEntity.from(text));
        } catch (Exception error) {
            throw new IllegalStateException("测试载荷序列化失败", error);
        }
    }
}
