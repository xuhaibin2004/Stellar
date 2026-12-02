package com.stellarloft.governance.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 动态敏感词词条实体（{@code t_sensitive_word}，V53）。
 *
 * <p><b>为什么没有 {@code @TableLogic}</b>：本表刻意不建 {@code deleted} 列。临时下线用
 * {@code is_active = 0} 停用保留（仍占唯一键，重复录入会被拒）；删除接口是<b>物理删除</b>，
 * 目的是释放唯一键让同名词可以重新录入。完整操作轨迹永久留在 {@code t_moderation_log}。
 * MyBatis-Plus 的全局 {@code logic-delete-field: deleted} 只对拥有该属性的实体生效，
 * 因此本实体不会被自动追加 {@code deleted = 0} 条件。
 *
 * <p><b>双列 {@code word} / {@code normalizedWord}</b>：前者是管理员录入的展示原文，后者是
 * NFKC + 去零宽 + 小写后的匹配形态，唯一键 {@code uk_sensitive_word_norm} 建在后者上——
 * 只改大小写、全半角或插零宽字符的变体在入库时就被挡住，而不是等匹配时才发现重复。
 *
 * <p><b>保密纪律</b>：本类只用于服务端内部读写。下发给消费端的对象是
 * {@code SensitiveWordEntry}（只带归一化词与匹配模式），审计 detail 只写长度与结构化元信息，
 * 日志只写 {@code id / version / count}——词条原文不出服务端。
 */
@Getter
@Setter
@TableName("t_sensitive_word")
public class SensitiveWord {

    /** 来源：管理员单个录入 */
    public static final String SOURCE_MANUAL = "MANUAL";

    /** 来源：批量导入 */
    public static final String SOURCE_IMPORT = "IMPORT";

    @TableId
    private Long id;

    /** 管理员录入原文（trim 后非空、≤64） */
    private String word;

    /** 归一化词条（NFKC + 去零宽 + 小写，非空、≤64）；唯一键建在这一列 */
    private String normalizedWord;

    /** 分类：ABUSE / PORNOGRAPHY / ILLEGAL / ADVERTISEMENT / SPAM / OTHER */
    private String category;

    /** 匹配模式：CONTAINS / WHOLE_WORD */
    private String matchMode;

    /** 1 启用 / 0 停用（停用后不参与拦截，记录保留） */
    private Integer isActive;

    /** 来源：MANUAL / IMPORT */
    private String source;

    /** 管理员备注（误杀说明 / 来源工单） */
    private String remark;

    /** 创建管理员 ID */
    private Long createdBy;

    /** 最近修改管理员 ID */
    private Long updatedBy;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
