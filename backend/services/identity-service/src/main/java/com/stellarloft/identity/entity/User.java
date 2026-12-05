package com.stellarloft.identity.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.stellarloft.identity.api.UserRole;
import com.stellarloft.identity.vo.UserStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import com.stellarloft.identity.service.UserService;

/**
 * 用户实体（t_user）。
 * 不使用 @Data：避免继承/持久化场景下 Lombok 生成的 equals/hashCode 带来的隐患，
 * 实体只做数据载体，等值比较按需显式实现。
 */
@Getter
@Setter
@TableName("t_user")
public class User {

    public static final String ROLE_USER = UserRole.USER;
    public static final String ROLE_MODERATOR = UserRole.MODERATOR;
    public static final String ROLE_ADMIN = UserRole.ADMIN;

    public static final String STATUS_ACTIVE = UserStatus.ACTIVE;
    public static final String STATUS_DISABLED = UserStatus.DISABLED;
    public static final String STATUS_BANNED = UserStatus.BANNED;

    /** 雪花 ID */
    @TableId
    private Long id;

    /** 用户名，统一小写存储 */
    private String username;

    /** 邮箱，统一小写存储，可空 */
    private String email;

    /** 邮箱验证时间；NULL = 未验证（账号安全轮次新增） */
    private LocalDateTime emailVerifiedAt;

    /** AES-GCM 加密的 TOTP 种子；NULL = 未设置（两步验证轮次新增） */
    private String totpSecret;

    /** 两步验证启用时间；NULL = 未启用 */
    private LocalDateTime totpEnabledAt;

    /** 最近一次成功校验的时间步（epochSecond / 30），防重放 */
    private Long totpLastUsedStep;

    /** 管理员强制两步验证：1 = 登录必须先完成两步验证注册；用户不可自行关闭（管理员账号安全轮次新增） */
    private Integer totpRequired;

    /** 手机号，可空 */
    private String phone;

    /** BCrypt 哈希，永不外泄 */
    private String passwordHash;

    /** 展示昵称 */
    private String nickname;

    /** 头像相对路径，如 /uploads/avatars/xxx.png */
    private String avatarUrl;

    /** 个人简介 */
    private String bio;

    /** 角色：USER / MODERATOR / ADMIN */
    private String role;

    /** 状态：ACTIVE / DISABLED / BANNED */
    private String status;

    /** 封禁到期时间；NULL 且 status=BANNED 表示永久封禁（治理域轮次新增） */
    private LocalDateTime bannedUntil;

    /**
     * 禁言到期时间；NULL 表示未禁言。
     * 到期由「请求触发的惰性解除」与「每分钟的 UserPunishmentExpiryJob 清扫」共同恢复。
     */
    private LocalDateTime mutedUntil;

    /** 最近一次处罚原因（解封 / 解除禁言 / 到期恢复时清空） */
    private String punishReason;

    /**
     * 注销冻结时间（V54）；NULL = 从未发起过注销冻结。
     *
     * <p>注销是两阶段的：先在本地短事务里冻结（{@code status=DISABLED} + 吊销全部令牌），
     * 再跨服务清理远端数据，最后才匿名化 + 逻辑删除。远端失败时本列保留，
     * 用户用同一未消费 token 重试即可续跑。
     *
     * <p>必须与 {@code status} 一起判断：管理员停用同样是 {@code DISABLED}，但本列为 NULL，
     * 那种账号不得借注销链接自行清空数据。
     */
    private LocalDateTime deletionFrozenAt;

    /** 发帖数（内容域轮次维护） */
    private Integer postCount;

    /** 回答数（问答域轮次起真实维护：回答 +1 / 删除回答 -1） */
    private Integer answerCount;

    /**
     * 被采纳回答数（内容域采纳链路经 Outbox 异步维护：被采纳 +1 / 取消或删除已采纳 -1）。
     *
     * <p>采纳榜（{@code LeaderboardMapper.acceptedTop}）只查本列，不再跨库 JOIN
     * {@code t_answer}——这是 5 库垂直拆分后 identity 域零跨库直查的前提。
     */
    private Integer acceptedAnswerCount;

    /** 提问数（问答域轮次维护：提问 +1 / 删除问题 -1） */
    private Integer questionCount;

    /** 粉丝数（被关注 +1 / 取消关注 -1） */
    private Integer followerCount;

    /** 关注数（关注 +1 / 取消关注 -1，上限 500） */
    private Integer followingCount;

    /** 获赞数（互动域轮次维护） */
    private Integer likeReceivedCount;

    /** 声望值（激励成长轮次维护：实际变更经 UserService.adjustReputation 记账；等级由本列实时计算，不落库） */
    private Integer reputation;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 逻辑删除：0 否 / 1 是 */
    @TableLogic
    private Integer deleted;
}
