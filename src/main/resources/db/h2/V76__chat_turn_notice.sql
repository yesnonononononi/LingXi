-- ------------------------------------------------------------
-- V76：轮次提示独立成列（chat_turn.notice）
--
-- 为什么不要继续挤在 error_reason 里：那一列的语义是「这一轮为什么失败」，
--   只有 status = FAILED 时才该被渲染。而「待处理输入已保留」「外部代理会话已重建、
--   历史未能续接」是成功轮次也要说的话 —— 两者共列就只能靠前端按标记切文本，
--   切错一个字提示就消失，失败原因还会把提示当成原因显示出来。
--
-- 为什么保留旧列不动：失败原因本来就是它，历史数据与写入路径都还在用。
--
-- 回填：已经被写进 error_reason 的提示按同一标记搬回新列，避免升级后老会话
--   里那些提示凭空消失；搬完把标记及以后的内容从失败原因里切掉（切空了写 NULL）。
-- ------------------------------------------------------------
ALTER TABLE chat_turn ADD COLUMN IF NOT EXISTS notice CLOB NULL;

UPDATE chat_turn
SET notice = SUBSTRING(error_reason, LOCATE('待处理输入已保留：', error_reason)),
    error_reason = NULLIF(TRIM(REPLACE(REPLACE(
        SUBSTRING(error_reason, 1, LOCATE('待处理输入已保留：', error_reason) - 1),
        CHAR(13), ''), CHAR(10), ' ')), '')
WHERE error_reason LIKE '%待处理输入已保留：%';
