package com.stellarloft.mail.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.mail.entity.EmailOutbox;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 邮件 outbox。
 *
 * <p>所有 SQL 都是普通 @Select / @Update / @Delete 文本块（不以 script 标签开头），
 * 小于号可以直接写；不要加动态标签。
 *
 * <p>状态字面量只能写在 SQL 里（SQL 无法引用 Java 常量）；Java 侧一律用 {@code MailStatus.*}，
 * 两边取值必须一致。三张邮件表都没有 deleted 列，因此手写 SQL 不会被逻辑删除改写。
 */
public interface EmailOutboxMapper extends BaseMapper<EmailOutbox> {

    /** 最近一次成功投递时间（邮件设置页展示）；从未发送返回 null */
    @Select("""
            SELECT MAX(sent_at)
            FROM t_email_outbox
            WHERE user_id = #{userId}
              AND status = 'SENT'
            """)
    LocalDateTime findLastSentAt(@Param("userId") Long userId);

    /** 运营指标：指定状态的当前积压量。 */
    @Select("SELECT COUNT(*) FROM t_email_outbox WHERE status = #{status}")
    long countByStatus(@Param("status") String status);

    /** 运营指标：已过期但仍未恢复的投递租约。 */
    @Select("SELECT COUNT(*) FROM t_email_outbox WHERE status = 'SENDING' AND lease_until < #{now}")
    long countExpiredLeases(@Param("now") LocalDateTime now);

    /** 待投递 id（按 id 升序，保证公平）；只取 PENDING 且已到时间的行 */
    @Select("""
            SELECT id
            FROM t_email_outbox
            WHERE status = 'PENDING'
              AND next_attempt_at <= #{now}
            ORDER BY id
            LIMIT #{limit}
            """)
    List<Long> findPendingIds(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /** 抢占：建立独占租约并把本次尝试计入 attempts；返回 0 表示已被其他 worker 抢走 */
    @Update("""
            UPDATE t_email_outbox
            SET status = 'SENDING',
                claim_token = #{claimToken},
                lease_until = #{leaseUntil},
                delivery_started_at = NULL,
                attempts = attempts + 1,
                updated_at = #{now}
            WHERE id = #{id}
              AND status = 'PENDING'
              AND next_attempt_at <= #{now}
            """)
    int claim(@Param("id") Long id, @Param("claimToken") String claimToken,
              @Param("now") LocalDateTime now, @Param("leaseUntil") LocalDateTime leaseUntil);

    /** SMTP 开始处理该邮件；租约失效时不得进入 transport */
    @Update("""
            UPDATE t_email_outbox
            SET delivery_started_at = #{now},
                updated_at = #{now}
            WHERE id = #{id}
              AND status = 'SENDING'
              AND claim_token = #{claimToken}
              AND lease_until >= #{now}
            """)
    int markDeliveryStarted(@Param("id") Long id, @Param("claimToken") String claimToken,
                            @Param("now") LocalDateTime now);

    /** 发送期间续租；旧 worker 在租约被接管后无法续租 */
    @Update("""
            UPDATE t_email_outbox
            SET lease_until = #{leaseUntil},
                updated_at = #{now}
            WHERE id = #{id}
              AND status = 'SENDING'
              AND claim_token = #{claimToken}
              AND lease_until >= #{now}
            """)
    int renewLease(@Param("id") Long id, @Param("claimToken") String claimToken,
                   @Param("now") LocalDateTime now, @Param("leaseUntil") LocalDateTime leaseUntil);

    /** 投递成功确认；返回 0 表示租约已失效，结果只能转为 UNKNOWN 告警 */
    @Update("""
            UPDATE t_email_outbox
            SET status = 'SENT',
                sent_at = #{now},
                updated_at = #{now},
                last_error = NULL,
                deferred_until = NULL,
                claim_token = NULL,
                lease_until = NULL
            WHERE id = #{id}
              AND status = 'SENDING'
              AND claim_token = #{claimToken}
              AND lease_until >= #{now}
            """)
    int markSent(@Param("id") Long id, @Param("claimToken") String claimToken,
                 @Param("now") LocalDateTime now);

    /** 已进入 transport 但 DB 确认失败 / 投递结果不确定；不自动重发，也不进入 cleanup */
    @Update("""
            UPDATE t_email_outbox
            SET status = 'DELIVERY_UNKNOWN',
                last_error = #{lastError},
                updated_at = #{now},
                deferred_until = NULL,
                claim_token = NULL,
                lease_until = NULL
            WHERE id = #{id}
              AND status = 'SENDING'
              AND claim_token = #{claimToken}
              AND lease_until >= #{now}
            """)
    int markUnknown(@Param("id") Long id, @Param("claimToken") String claimToken,
                    @Param("lastError") String lastError, @Param("now") LocalDateTime now);

    /** 重试与瞬时失败终态共用；只有仍持有有效租约的 worker 可更新 */
    @Update("""
            UPDATE t_email_outbox
            SET status = #{status},
                attempts = #{attempts},
                next_attempt_at = #{nextAttemptAt},
                last_error = #{lastError},
                updated_at = #{now},
                deferred_until = NULL,
                claim_token = NULL,
                lease_until = NULL
            WHERE id = #{id}
              AND status = 'SENDING'
              AND claim_token = #{claimToken}
              AND lease_until >= #{now}
            """)
    int markRetry(@Param("id") Long id, @Param("claimToken") String claimToken,
                  @Param("status") String status, @Param("attempts") int attempts,
                  @Param("nextAttemptAt") LocalDateTime nextAttemptAt,
                  @Param("lastError") String lastError, @Param("now") LocalDateTime now);

    /** 硬退信终态：立即 FAILED，跳过剩余退避；与 suppression 写入处于同一事务 */
    @Update("""
            UPDATE t_email_outbox
            SET status = 'FAILED',
                failure_class = 'PERMANENT',
                attempts = #{attempts},
                next_attempt_at = #{now},
                last_error = #{lastError},
                updated_at = #{now},
                deferred_until = NULL,
                claim_token = NULL,
                lease_until = NULL
            WHERE id = #{id}
              AND status = 'SENDING'
              AND claim_token = #{claimToken}
              AND lease_until >= #{now}
            """)
    int markPermanentFailure(@Param("id") Long id, @Param("claimToken") String claimToken,
                             @Param("attempts") int attempts, @Param("lastError") String lastError,
                             @Param("now") LocalDateTime now);

    /** 投递前偏好复查不通过 / 未知类别：跳过，不再重试 */
    @Update("""
            UPDATE t_email_outbox
            SET status = 'SKIPPED',
                last_error = #{reason},
                updated_at = #{now},
                deferred_until = NULL,
                claim_token = NULL,
                lease_until = NULL
            WHERE id = #{id}
              AND status = 'SENDING'
              AND claim_token = #{claimToken}
              AND lease_until >= #{now}
            """)
    int markSkipped(@Param("id") Long id, @Param("claimToken") String claimToken,
                    @Param("reason") String reason, @Param("now") LocalDateTime now);

    /** 免打扰：释放租约并退回 PENDING 延期；不额外增加 attempts */
    @Update("""
            UPDATE t_email_outbox
            SET status = 'PENDING',
                next_attempt_at = #{nextAttemptAt},
                deferred_until = #{nextAttemptAt},
                updated_at = #{now},
                claim_token = NULL,
                lease_until = NULL
            WHERE id = #{id}
              AND status = 'SENDING'
              AND claim_token = #{claimToken}
              AND lease_until >= #{now}
            """)
    int deferQuiet(@Param("id") Long id, @Param("claimToken") String claimToken,
                   @Param("nextAttemptAt") LocalDateTime nextAttemptAt,
                   @Param("now") LocalDateTime now);

    /** 偏好变更：释放该用户所有因免打扰被延迟的 PENDING 行，下一 tick 重新判断 */
    @Update("""
            UPDATE t_email_outbox
            SET next_attempt_at = #{now},
                deferred_until = NULL,
                updated_at = #{now}
            WHERE user_id = #{userId}
              AND status = 'PENDING'
              AND deferred_until IS NOT NULL
            """)
    int releaseDeferred(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    /** 过期租约：未开始投递可重试；已开始投递必须保留 UNKNOWN，不能自动重发 */
    @Update("""
            UPDATE t_email_outbox
            SET status = CASE WHEN delivery_started_at IS NULL THEN 'PENDING' ELSE 'DELIVERY_UNKNOWN' END,
                next_attempt_at = CASE WHEN delivery_started_at IS NULL THEN #{now} ELSE next_attempt_at END,
                last_error = CASE WHEN delivery_started_at IS NULL THEN last_error ELSE 'DELIVERY_LEASE_EXPIRED' END,
                updated_at = #{now},
                deferred_until = CASE WHEN delivery_started_at IS NULL THEN NULL ELSE deferred_until END,
                claim_token = NULL,
                lease_until = NULL
            WHERE status = 'SENDING'
              AND lease_until < #{now}
            """)
    int recoverStuck(@Param("now") LocalDateTime now);

    /**
     * 保留期清理：只删终态，单批最多 {@code limit} 行。
     *
     * <p>DELIVERY_UNKNOWN 是有待人工核对的结果，绝不能自动删除；
     * PENDING / SENDING 也不能删。
     *
     * <p>必须分批：{@code DELETE ... LIMIT} 一次只删一批，积压量大时调用方要循环到返回 0 为止，
     * 否则每天只删 500 行，积压会无限增长。
     */
    @Delete("""
            DELETE FROM t_email_outbox
            WHERE status IN ('SENT', 'FAILED', 'SKIPPED')
              AND created_at < #{before}
            LIMIT #{limit}
            """)
    int cleanup(@Param("before") LocalDateTime before, @Param("limit") int limit);

    @Select("SELECT id FROM t_email_outbox WHERE dedupe_key = #{dedupeKey}")
    Long findIdByDedupeKey(@Param("dedupeKey") String dedupeKey);

    /** 账号注销：删除该用户全部 outbox 行（含 PENDING / SENDING），防止注销后继续发信。 */
    @Delete("DELETE FROM t_email_outbox WHERE user_id = #{userId}")
    int deleteByUserId(@Param("userId") Long userId);

    /**
     * 账号注销：删除该邮箱的<b>匿名</b>邮件行（V40 起注册验证码在建号前发出，{@code user_id} 为 NULL）。
     *
     * <p>为什么必须单独删：{@link #deleteByUserId} 按 {@code user_id} 匹配，删不到 {@code user_id IS NULL}
     * 的注册验证码行，而那几行含明文 {@code to_email} 与 6 位验证码（PII）。
     *
     * <p>为什么只删 {@code user_id IS NULL}：绑定用户的行已由 {@link #deleteByUserId} 覆盖，
     * 这里若不加条件会误删其他账号（同邮箱多账号场景）的邮件。
     *
     * <p>大小写：写入侧保留调用方传入的原始大小写，清理侧已把邮箱归一为小写，
     * 因此比较必须用 {@code LOWER(to_email)}。索引方面命中 {@code idx_user_created(user_id, created_at)}
     * 的 {@code user_id IS NULL} 前缀（匿名行只有注册验证码，范围很小），无需新增迁移。
     */
    @Delete("""
            DELETE FROM t_email_outbox
            WHERE user_id IS NULL
              AND LOWER(to_email) = #{email}
            """)
    int deleteAnonymousByEmail(@Param("email") String email);
}
