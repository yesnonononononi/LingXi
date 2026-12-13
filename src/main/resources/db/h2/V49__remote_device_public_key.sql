-- ------------------------------------------------------------
-- V49：远程接入改为「设备自持密钥」
--
-- 为什么不再由服务器签发长期凭证作为设备身份：token 是共享秘密，拿到即等于设备本身，
--   泄露后只能靠换签署密钥全量作废。改成设备自己生成密钥对、服务器只存公钥之后，
--   泄露的只有「证明自己有权访问」的能力，且撤销粒度精确到一行台账。
--
-- 为什么 fingerprint 要唯一：device_id 由服务器生成，但公钥可以被同一台设备重复登记。
--   指纹唯一把「同一把密钥占两行」挡在建表层，也让「撤销后重新接入」不会留下孤儿行。
--
-- 为什么允许 public_key 为空：V47 之前登记的设备没有公钥，其凭证体系已整体废弃，
--   这些行在重新接入前无法换取新 token（握手验签必然失败），保留行只为让撤销操作有对象。
--   新建行一律写入公钥与指纹。
-- ------------------------------------------------------------
ALTER TABLE remote_device ADD COLUMN IF NOT EXISTS public_key VARCHAR(1024);

ALTER TABLE remote_device ADD COLUMN IF NOT EXISTS fingerprint VARCHAR(80);

CREATE UNIQUE INDEX IF NOT EXISTS uk_remote_device_fingerprint ON remote_device (fingerprint);
