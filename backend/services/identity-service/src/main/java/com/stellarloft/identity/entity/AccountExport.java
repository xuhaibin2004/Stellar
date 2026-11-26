package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 数据导出任务。任务行与文件物理删除，因此不加 @TableLogic。 */
@Getter
@Setter
@TableName("t_account_export")
public class AccountExport {

    @TableId
    private Long id;

    private Long userId;

    private String status;

    private String filePath;

    private Long fileSize;

    private String error;

    private LocalDateTime createdAt;

    private LocalDateTime completedAt;
}