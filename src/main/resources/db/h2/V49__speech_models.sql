-- V49：语音模型配置（合成 / 识别各一路，关联 model_config.id；空表示未启用）

ALTER TABLE user_configs ADD COLUMN IF NOT EXISTS speech_model_id BIGINT;
ALTER TABLE user_configs ADD COLUMN IF NOT EXISTS transcription_model_id BIGINT;
