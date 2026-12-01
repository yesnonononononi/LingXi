package com.summit.dp.shared.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 批量删除会话结果。
 *
 * <p>批量必然存在部分失败（典型是会话仍在执行中，被执行闸门拒绝）。因此结果必须同时给出
 * 「删掉了多少」与「哪些没删掉」：只回一个布尔的话，前端无法决定侧栏该保留哪几行，
 * 只能整批回滚或整批丢弃 —— 前者让已删掉的会话变成幽灵行，后者把没删掉的行凭空抹掉。</p>
 */
@Data
@Builder
public class SessionBatchDeleteVO {
    /**
     * 成功删除的**根会话**条数。
     *
     * <p>每棵树（根 + 其全部子会话）按一个删除单元计：子会话随根一起走，
     * 把它们也计入会让「勾了 3 条却显示删了 7 条」这种数字对不上勾选数量。
     */
    private int deleted;

    /**
     * 删除失败的根会话 id（业务拒绝：仍在执行中）。
     *
     * <p>按字符串下发：雪花 id 走 JSON 数字会被 JS 抹掉精度。</p>
     */
    private List<String> failedIds;
}
