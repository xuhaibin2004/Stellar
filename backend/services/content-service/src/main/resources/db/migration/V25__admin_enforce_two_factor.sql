-- 管理员账号安全视图（V25）：t_user 加强制两步验证标记一列。只增不改，存量用户默认 0 不受影响。

ALTER TABLE t_user
    ADD COLUMN totp_required TINYINT NOT NULL DEFAULT 0
        COMMENT '管理员强制两步验证：1 = 登录必须先完成两步验证注册；用户不可自行关闭（第二十七轮新增）'
        AFTER totp_last_used_step;
