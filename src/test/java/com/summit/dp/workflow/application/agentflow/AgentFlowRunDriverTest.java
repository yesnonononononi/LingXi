package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 裁判故障的抉择投递：选票由另一条线程送进来，抢在调度线程等之前的、送错的、被停止抢先生的都容易出错。
 */
class AgentFlowRunDriverTest {

    @Test
    @DisplayName("开槽即拿等待句柄：用户抢在调度线程等之前拍板，选票也不丢")
    void decisionReachesTheWaiterEvenBeforeItWaits() {
        AgentFlowRunDriver driver = new AgentFlowRunDriver(1L);

        CompletableFuture<AgentFlowJudgeDecision> waiting = driver.expectDecision();
        driver.decide(AgentFlowJudgeDecision.RETRY_JUDGE);

        assertEquals(AgentFlowJudgeDecision.RETRY_JUDGE, waiting.join(), "先送到的选票必须留在句柄上");
    }

    @Test
    @DisplayName("已经等着的人被叫醒：选票原样带回调度线程")
    void decisionWakesBlockingWaiter() throws Exception {
        AgentFlowRunDriver driver = new AgentFlowRunDriver(2L);
        CompletableFuture<AgentFlowJudgeDecision> waiting = driver.expectDecision();
        CompletableFuture<AgentFlowJudgeDecision> waiter = CompletableFuture.supplyAsync(waiting::join);

        driver.decide(AgentFlowJudgeDecision.TERMINATE);

        assertEquals(AgentFlowJudgeDecision.TERMINATE, waiter.get(5, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("等抉择时点停止：等待句柄以空值完成，调度线程转头去落 CANCELLED")
    void stopWhileWaitingMeansNoDecision() throws Exception {
        AgentFlowRunDriver driver = new AgentFlowRunDriver(3L);
        CompletableFuture<AgentFlowJudgeDecision> waiting = driver.expectDecision();
        CompletableFuture<AgentFlowJudgeDecision> waiter = CompletableFuture.supplyAsync(waiting::join);

        driver.requestStop();

        assertNull(waiter.get(5, TimeUnit.SECONDS));
        assertEquals(true, driver.stopRequested());
    }

    @Test
    @DisplayName("没有等着的运行或选票已过期：明确拒绝，不静默吞掉用户的手脚慢")
    void staleDecisionIsRejected() {
        AgentFlowRunDriver driver = new AgentFlowRunDriver(4L);
        assertThrows(ClientException.class, () -> driver.decide(AgentFlowJudgeDecision.CONTINUE_SUCCESS),
                "没人等着时收到选票，说明界面上的按钮已经过期");

        driver.expectDecision();
        driver.decide(AgentFlowJudgeDecision.CONTINUE_SUCCESS);
        assertThrows(ClientException.class, () -> driver.decide(AgentFlowJudgeDecision.ROUTE_FAIL));
    }
}
