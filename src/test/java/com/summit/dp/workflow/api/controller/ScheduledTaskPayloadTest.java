package com.summit.dp.workflow.api.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 定时任务保存接口的线上载荷契约。
 *
 * <p>请求体是前端表单直接铺出来的整表，接口层只要有一个前端会发的字段认不出来，Jackson 就在
 * 反序列化阶段拒掉整个请求（{@code Unrecognized field}），表现为「存哪个任务都失败」——
 * 后端把 {@code workspaceId} 换成 {@code cwd} 时就是这样：表单还在发旧键，一条任务都存不进去。
 * 所以这里用前端真实发送的键集直接反序列化，缺一个就红。</p>
 */
class ScheduledTaskPayloadTest {

    /** 与前端 {@code ScheduledTaskFormPanel.vue} 的 submit 载荷保持一致。 */
    private static final String FRONTEND_PAYLOAD = """
            {"title":"夜间回归","inputText":"跑一遍全量回归并汇总失败项","modelId":"3","agentId":"4",
             "cwd":"/repo/night","permissionMode":"FULL_ACCESS","scheduleType":"CRON",
             "intervalMs":null,"cronExpression":"0 9 * * *","timezone":"Asia/Shanghai",
             "retryIntervalPercent":25,"targetSuccessCount":3,"maxConsecutiveRetries":2,
             "runImmediately":true}
            """;

    @Test
    @DisplayName("前端保存载荷能被接口层完整接收")
    void frontendPayloadIsFullyAccepted() throws Exception {
        ScheduledTaskCommand command = new ObjectMapper().readValue(FRONTEND_PAYLOAD, ScheduledTaskCommand.class);

        assertEquals("夜间回归", command.title());
        assertEquals("跑一遍全量回归并汇总失败项", command.inputText());
        assertEquals(3L, command.modelId());
        assertEquals(4L, command.agentId());
        assertEquals("/repo/night", command.cwd(), "cwd 应随载荷落到命令上");
        assertEquals("FULL_ACCESS", command.permissionMode());
        assertEquals("CRON", command.scheduleType());
        assertEquals("0 9 * * *", command.cronExpression());
        assertEquals("Asia/Shanghai", command.timezone());
        assertEquals(25, command.retryIntervalPercent());
        assertEquals(3, command.targetSuccessCount());
        assertEquals(2, command.maxConsecutiveRetries());
        assertEquals(Boolean.TRUE, command.runImmediately());
    }
}
