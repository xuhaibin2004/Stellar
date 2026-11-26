package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 两步验证恢复码实体（t_user_recovery_code）。
 * 只存 SHA-256 哈希；没有 updated_at / deleted，只新增、消费（used_at）或物理删除。
 */
@Getter
@Setter
@TableName("t_user_recovery_code")
public class UserRecoveryCode {

    @TableId
    private Long id;

    private Long userId;

    /** SHA-256(规范化恢复码) 十六进制 */
    private String codeHash;

    private LocalDateTime usedAt;

    private LocalDateTime createdAt;
}