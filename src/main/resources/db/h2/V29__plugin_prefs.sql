-- 插件启停与 single 槽位仲裁偏好的持久化字段（JSON）
ALTER TABLE user_configs ADD COLUMN IF NOT EXISTS plugin_prefs_json TEXT DEFAULT NULL;
