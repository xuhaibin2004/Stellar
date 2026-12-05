-- 会话级吊销（V31）：t_user_token 增加会话家族 ID 与吊销原因。
-- session_id 在同一登录设备的多次 refresh 轮换间保持不变，access token 通过 sid claim 关联；
-- revoked_reason 用于区分「轮换导致的吊销」（可判定 refresh 重放）与登出/管理员吊销。

ALTER TABLE t_user_token
    ADD COLUMN session_id VARCHAR(36) NULL
        COMMENT '会话家族 ID（同一登录设备轮换后不变）' AFTER device_id,
    ADD COLUMN revoked_reason VARCHAR(32) NULL
        COMMENT '吊销原因：ROTATED / LOGOUT / SESSION_REVOKED / ALL' AFTER revoked_at;

-- 历史行没有会话家族：用稳定且唯一的 legacy-{id} 回填，旧 token 仍可自然过期。
UPDATE t_user_token
SET session_id = CONCAT('legacy-', id)
WHERE session_id IS NULL;

ALTER TABLE t_user_token
    MODIFY COLUMN session_id VARCHAR(36) NOT NULL
        COMMENT '会话家族 ID（同一登录设备轮换后不变）',
    ADD KEY idx_session (session_id);
