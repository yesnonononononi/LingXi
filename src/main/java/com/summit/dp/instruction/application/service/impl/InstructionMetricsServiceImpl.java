package com.summit.dp.instruction.application.service.impl;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.instruction.api.vo.InstructionMetricsVO;
import com.summit.dp.instruction.application.service.InstructionMetricsService;
import com.summit.dp.instruction.application.support.InstructionTextReader;
import com.summit.dp.instruction.domain.model.InstructionSample;
import com.summit.dp.instruction.domain.model.InstructionSimilarity;
import com.summit.dp.instruction.domain.repository.InstructionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/**
 * 预测质量快照：最近 N 条预测按口径版本分桶，算接受率与隐性命中率。
 *
 * <p>为什么要「隐性命中」而不只看接受率：用户不点 Tab、自己敲出同一句话时预测其实也是对的。
 * 只看接受率会把真实效果算低，进而误导「加不加上下文」的判断。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InstructionMetricsServiceImpl implements InstructionMetricsService {

    /** 默认样本量：本地库一天几十轮，200 条足够看出趋势，又不至于把老口径的样本全算进来。 */
    private static final int DEFAULT_SAMPLE_LIMIT = 200;
    private static final int MAX_SAMPLE_LIMIT = 1_000;

    private final InstructionRepository instructionRepository;
    private final InstructionTextReader textReader;

    @Override
    public Result<InstructionMetricsVO> snapshot(Integer limit) {
        int sampleLimit = resolveLimit(limit);
        List<InstructionSample> samples = instructionRepository.recentSamples(sampleLimit);

        TreeMap<Integer, Bucket> buckets = new TreeMap<>(Comparator.reverseOrder());
        for (InstructionSample sample : samples) {
            buckets.computeIfAbsent(sample.promptVersion(), ignored -> new Bucket()).accept(sample, textReader);
        }

        List<InstructionMetricsVO.VersionMetricsVO> views = new ArrayList<>(buckets.size());
        buckets.forEach((version, bucket) -> views.add(bucket.toView(version)));
        return Result.success(InstructionMetricsVO.builder().sampleLimit(sampleLimit).buckets(views).build());
    }

    private int resolveLimit(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_SAMPLE_LIMIT;
        }
        return Math.min(limit, MAX_SAMPLE_LIMIT);
    }

    private static double ratio(long numerator, long denominator) {
        return denominator == 0 ? 0d : Math.round((double) numerator / denominator * 10_000d) / 10_000d;
    }

    /** 均值统一保留四位小数，避免接口回一堆浮点噪声。 */
    private static double average(double sum, long count) {
        return count == 0 ? 0d : Math.round(sum / count * 10_000d) / 10_000d;
    }

    /** 单版本累加器：样本逐条喂进来，出账时才换算比率。 */
    private static final class Bucket {
        private long total;
        private long accepted;
        private long evaluated;
        private long prefixHits;
        private double similaritySum;

        private void accept(InstructionSample sample, InstructionTextReader textReader) {
            total++;
            if (sample.acceptedAt() != null) {
                accepted++;
            }
            String actual = textReader.userTextOf(sample.actualPayload());
            if (actual == null || actual.isBlank()) {
                // 最后一轮还没有下文：算「尚未评估」，不是「预测错了」。
                return;
            }
            InstructionSimilarity.Score score = InstructionSimilarity.score(sample.prediction(), actual);
            evaluated++;
            similaritySum += score.similarity();
            if (score.prefixHit()) {
                prefixHits++;
            }
        }

        private InstructionMetricsVO.VersionMetricsVO toView(int promptVersion) {
            return InstructionMetricsVO.VersionMetricsVO.builder()
                    .promptVersion(promptVersion)
                    .total(total)
                    .accepted(accepted)
                    .acceptRate(ratio(accepted, total))
                    .evaluated(evaluated)
                    .prefixHits(prefixHits)
                    .prefixHitRate(ratio(prefixHits, evaluated))
                    .avgSimilarity(average(similaritySum, evaluated))
                    .build();
        }
    }
}
