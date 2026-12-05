package com.stellarloft.common.outbox.map;

import com.stellarloft.common.outbox.OutboxMessage;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * t_event_outbox / t_event_inbox 访问入口。
 *
 * <p>认领策略：同一 aggregate_key 只允许最小 id 的未终态行在途，保证同一用户的
 * 声望/计数命令严格按产生顺序投递；多实例通过 markSending 的条件更新抢占。
 */
@Mapper
public interface OutboxMapper {

    @Insert("""
            INSERT INTO t_event_outbox
              (event_id, producer, topic, event_type, aggregate_key, payload,
               status, attempts, next_retry_at, created_at, updated_at)
            VALUES
              (#{eventId}, #{producer}, #{topic}, #{eventType}, #{aggregateKey}, #{payload},
               'PENDING', 0, #{nextRetryAt}, #{createdAt}, #{updatedAt})
            """)
    int insert(OutboxMessage message);

    @Select("""
            SELECT o.id
            FROM t_event_outbox o
            JOIN (
                SELECT aggregate_key, MIN(id) AS min_id
                FROM t_event_outbox
                WHERE producer = #{producer}
                  AND status IN ('PENDING', 'SENDING')
                GROUP BY aggregate_key
            ) m ON m.min_id = o.id
            WHERE o.status = 'PENDING'
              AND o.next_retry_at <= #{now}
            ORDER BY o.id
            LIMIT #{limit}
            """)
    List<Long> selectClaimableIds(@Param("producer") String producer,
                                  @Param("now") LocalDateTime now,
                                  @Param("limit") int limit);

    @Update("""
            UPDATE t_event_outbox
            SET status = 'SENDING', claim_id = #{claimId}, updated_at = #{now}
            WHERE id = #{id} AND status = 'PENDING'
            """)
    int markSending(@Param("id") Long id,
                    @Param("claimId") String claimId,
                    @Param("now") LocalDateTime now);

    @Select("""
            SELECT id, event_id AS eventId, producer, topic, event_type AS eventType,
                   aggregate_key AS aggregateKey, payload, status, attempts,
                   next_retry_at AS nextRetryAt, claim_id AS claimId, last_error AS lastError,
                   created_at AS createdAt, updated_at AS updatedAt, sent_at AS sentAt
            FROM t_event_outbox
            WHERE id = #{id}
            """)
    OutboxMessage selectById(@Param("id") Long id);

    /**
     * 投递成功回写。
     *
     * <p><b>必须带乐观围栏</b> {@code status = 'SENDING' AND claim_id = #{claimId}}：
     * 慢投递期间行可能已被 {@link #recoverStuck} 回收并被实例 B 重新认领，
     * 只有仍持有本次认领的实例才能改终态。返回 0 = 租约已丢失，调用方不得计入投递成功。
     */
    @Update("""
            UPDATE t_event_outbox
            SET status = 'SENT', claim_id = NULL, last_error = NULL,
                sent_at = #{now}, updated_at = #{now}
            WHERE id = #{id} AND status = 'SENDING' AND claim_id = #{claimId}
            """)
    int markSent(@Param("id") Long id, @Param("claimId") String claimId, @Param("now") LocalDateTime now);

    /** 跳过回写；围栏同 {@link #markSent}，返回 0 = 租约已丢失。 */
    @Update("""
            UPDATE t_event_outbox
            SET status = 'SKIPPED', claim_id = NULL, last_error = #{reason},
                updated_at = #{now}
            WHERE id = #{id} AND status = 'SENDING' AND claim_id = #{claimId}
            """)
    int markSkipped(@Param("id") Long id,
                    @Param("claimId") String claimId,
                    @Param("reason") String reason,
                    @Param("now") LocalDateTime now);

    /** 永久失败回写；围栏同 {@link #markSent}，返回 0 = 租约已丢失。 */
    @Update("""
            UPDATE t_event_outbox
            SET status = 'FAILED', claim_id = NULL, last_error = #{error},
                updated_at = #{now}
            WHERE id = #{id} AND status = 'SENDING' AND claim_id = #{claimId}
            """)
    int markFailed(@Param("id") Long id,
                   @Param("claimId") String claimId,
                   @Param("error") String error,
                   @Param("now") LocalDateTime now);

    /** 退避重试回写；围栏同 {@link #markSent}，返回 0 = 租约已丢失。 */
    @Update("""
            UPDATE t_event_outbox
            SET status = 'PENDING', claim_id = NULL, attempts = #{attempts},
                next_retry_at = #{nextRetryAt}, last_error = #{error}, updated_at = #{now}
            WHERE id = #{id} AND status = 'SENDING' AND claim_id = #{claimId}
            """)
    int markRetry(@Param("id") Long id,
                  @Param("claimId") String claimId,
                  @Param("attempts") int attempts,
                  @Param("nextRetryAt") LocalDateTime nextRetryAt,
                  @Param("error") String error,
                  @Param("now") LocalDateTime now);

    /**
     * 回收崩溃实例遗留的 SENDING 行。
     *
     * <p>拆库后每个服务只在自己的 schema 里有一张 {@code t_event_outbox}，本可以不按 producer
     * 过滤；但加上 producer 条件有两个实际收益：与 {@code selectClaimableIds} 的扫描范围严格一致
     * （不会回收本实例根本不负责投递的队列），以及未来若某个服务在一个库里放多条 producer 队列时
     * 不会互相抢租约。
     */
    @Update("""
            UPDATE t_event_outbox
            SET status = 'PENDING', claim_id = NULL, updated_at = #{now}
            WHERE producer = #{producer} AND status = 'SENDING' AND updated_at < #{cutoff}
            """)
    int recoverStuck(@Param("producer") String producer,
                     @Param("now") LocalDateTime now,
                     @Param("cutoff") LocalDateTime cutoff);

    /**
     * 保留期清理：单批最多 {@code limit} 行。
     *
     * <p>必须带 LIMIT：{@code t_event_outbox} 保留 7 天、{@code t_event_inbox} 保留 30 天，
     * 积压大时无界 DELETE 会在一个事务里删掉数十万行，长时间持锁、undo 膨胀，
     * 还会与每秒一次的 {@code OutboxDispatcher} 认领/状态更新争锁。调用方要循环到
     * 返回行数小于 {@code limit} 为止（见 {@code OutboxRetentionCleaner}）。
     *
     * <p>不加 ORDER BY：保留期删除不要求确定性，排序反而让 MySQL 先排序全部命中行。
     */
    @Delete("""
            DELETE FROM t_event_outbox
            WHERE producer = #{producer} AND status = 'SENT' AND sent_at < #{cutoff}
            LIMIT #{limit}
            """)
    int deleteSentBefore(@Param("producer") String producer, @Param("cutoff") LocalDateTime cutoff,
                         @Param("limit") int limit);

    /** 保留期清理：单批最多 {@code limit} 行（见 {@link #deleteSentBefore}）。 */
    @Delete("""
            DELETE FROM t_event_outbox
            WHERE producer = #{producer} AND status = 'FAILED' AND updated_at < #{cutoff}
            LIMIT #{limit}
            """)
    int deleteFailedBefore(@Param("producer") String producer, @Param("cutoff") LocalDateTime cutoff,
                           @Param("limit") int limit);

    @Delete("""
            DELETE FROM t_event_outbox
            WHERE producer = #{producer} AND status = 'SKIPPED' AND updated_at < #{cutoff}
            LIMIT #{limit}
            """)
    int deleteSkippedBefore(@Param("producer") String producer, @Param("cutoff") LocalDateTime cutoff,
                            @Param("limit") int limit);

    @Select("""
            SELECT id, event_id AS eventId, producer, topic, event_type AS eventType,
                   aggregate_key AS aggregateKey, payload, status, attempts,
                   next_retry_at AS nextRetryAt, claim_id AS claimId, last_error AS lastError,
                   created_at AS createdAt, updated_at AS updatedAt, sent_at AS sentAt
            FROM t_event_outbox
            WHERE producer = #{producer} AND status = 'FAILED'
            ORDER BY updated_at, id LIMIT #{limit} OFFSET #{offset}
            """)
    List<OutboxMessage> selectFailed(@Param("producer") String producer,
                                     @Param("limit") int limit, @Param("offset") int offset);

    @Update("""
            UPDATE t_event_outbox SET status = 'PENDING', attempts = 0, next_retry_at = #{now},
              claim_id = NULL, last_error = NULL, updated_at = #{now}
            WHERE id = #{id} AND producer = #{producer} AND status = 'FAILED'
            """)
    int replayFailed(@Param("id") Long id, @Param("producer") String producer,
                     @Param("now") LocalDateTime now);

    @Select("""
            SELECT COUNT(*) FROM t_event_outbox
            WHERE producer = #{producer} AND status = #{status}
            """)
    int countByStatus(@Param("producer") String producer, @Param("status") String status);

    @Select("""
            SELECT MIN(created_at) FROM t_event_outbox
            WHERE producer = #{producer} AND status = 'PENDING'
            """)
    LocalDateTime oldestPending(@Param("producer") String producer);

    @Insert("""
            INSERT IGNORE INTO t_event_inbox(consumer, event_id, received_at)
            VALUES (#{consumer}, #{eventId}, #{now})
            """)
    int insertIgnoreInbox(@Param("consumer") String consumer,
                          @Param("eventId") String eventId,
                          @Param("now") LocalDateTime now);

    @Select("SELECT COUNT(*) FROM t_event_inbox WHERE consumer = #{consumer}")
    int countInbox(@Param("consumer") String consumer);

    /** 保留期清理：单批最多 {@code limit} 行（见 {@link #deleteSentBefore}）。 */
    @Delete("""
            DELETE FROM t_event_inbox
            WHERE consumer = #{consumer} AND received_at < #{cutoff}
            LIMIT #{limit}
            """)
    int deleteInboxBefore(@Param("consumer") String consumer, @Param("cutoff") LocalDateTime cutoff,
                          @Param("limit") int limit);
}
