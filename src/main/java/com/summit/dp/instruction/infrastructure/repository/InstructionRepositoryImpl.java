package com.summit.dp.instruction.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.instruction.domain.model.Instruction;
import com.summit.dp.instruction.domain.model.InstructionSample;
import com.summit.dp.instruction.domain.repository.InstructionRepository;
import com.summit.dp.instruction.infrastructure.persistence.mapper.InstructionMapper;
import com.summit.dp.instruction.infrastructure.persistence.po.InstructionPredictPO;
import com.summit.dp.instruction.infrastructure.persistence.po.InstructionSamplePO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class InstructionRepositoryImpl extends AbstractRepository<Instruction, InstructionPredictPO, Long>
        implements InstructionRepository {

    private final InstructionMapper instructionMapper;

    @Override
    protected BaseMapper<InstructionPredictPO> mapper() {
        return instructionMapper;
    }

    @Override
    public Optional<Instruction> findBySessionAndTurn(Long sessionId, Long turnId) {
        if (sessionId == null || turnId == null) {
            return Optional.empty();
        }
        // 唯一索引保证一轮只有一行；orderBy 只是为了容忍历史遗留的重复行。
        return findBy(new LambdaQueryWrapper<InstructionPredictPO>()
                .eq(InstructionPredictPO::getSessionId, sessionId)
                .eq(InstructionPredictPO::getTurnId, turnId)
                .orderByDesc(InstructionPredictPO::getId)
                .last("LIMIT 1"));
    }

    @Override
    public void markAccepted(Long sessionId, Long turnId) {
        if (sessionId == null || turnId == null) {
            return;
        }
        // 命中 0 行可能意味着「已采纳过」或「该轮没有预测行」，两种都不是错误。
        instructionMapper.markAccepted(sessionId, turnId);
    }

    @Override
    public List<InstructionSample> recentSamples(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return instructionMapper.selectRecentSamples(limit).stream()
                .map(sample -> new InstructionSample(
                        versionOrDefault(sample.getPromptVersion()),
                        sample.getAcceptedAt(), sample.getPrediction(), sample.getActualPayload()))
                .toList();
    }

    /**
     * 列有 DEFAULT 1，理论上不会读到 null；仍然兜一次是因为这里读的是历史行，
     * 「版本未知」必须落在基线桶里，而不是让整次度量抛空指针。
     */
    private static int versionOrDefault(Integer promptVersion) {
        return promptVersion == null ? Instruction.BASELINE_PROMPT_VERSION : promptVersion;
    }

    @Override
    protected InstructionPredictPO toPO(Instruction entity) {
        return InstructionPredictPO.builder()
                .id(entity.getId())
                .sessionId(entity.getSessionId())
                .turnId(entity.getTurnId())
                .modelId(entity.getModelId())
                .nextInstruction(entity.getNextInstruction())
                .promptVersion(entity.getPromptVersion())
                .acceptedAt(entity.getAcceptedAt())
                .createTime(entity.getCreateAt())
                .updateTime(entity.getUpdateAt())
                .build();
    }

    @Override
    protected Instruction toModel(InstructionPredictPO po) {
        return Instruction.builder()
                .id(po.getId())
                .sessionId(po.getSessionId())
                .turnId(po.getTurnId())
                .modelId(po.getModelId())
                .nextInstruction(po.getNextInstruction())
                .promptVersion(po.getPromptVersion())
                .acceptedAt(po.getAcceptedAt())
                .createAt(po.getCreateTime())
                .updateAt(po.getUpdateTime())
                .build();
    }
}
