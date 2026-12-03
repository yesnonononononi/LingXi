-- ------------------------------------------------------------
-- V47：远程接入设备台账（remote_device）
--
-- 为什么落库：Bearer token 只能证明「签名是真的」，证明不了「这个设备还有权访问」。
--   撤销必须能作用于已经发出去的 token，否则「踢下线」只能靠换 secret —— 那会把
--   本机桌面端一起踢掉。判据就一条：token 里的 device_id 必须在本表里存在。
--
-- 为什么本机桌面端也占一行（device_id = 'local-desktop'）：鉴权不设来源豁免。
--   回环与局域网走同一套校验，桌面端只是「另一个已登记设备」，撤销语义因此统一。
--   该行由启动期 ensure，不允许撤销 —— 删它等于把桌面端锁在门外。
--
-- 为什么没有 last_seen_at：只有「最近使用时间」这一个用途，却要在每次鉴权通过时写库。
--   设备列表不需要它，因此不加一个只增负担的列。
--
-- 为什么 device_id 做主键而不是自增 id + 唯一键：token 的 subject 就是 device_id，
--   鉴权链路只按它查一行，多余的自增键没有任何调用方。
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS remote_device (
    device_id   VARCHAR(64)  NOT NULL PRIMARY KEY,
    name        VARCHAR(64)  NOT NULL,
    kind        VARCHAR(16)  NOT NULL,
    created_at  TIMESTAMP(3) NOT NULL
);
