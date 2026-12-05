package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.User;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.stellarloft.identity.service.impl.UserServiceImpl;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户表 Mapper。跨模块禁止直接注入，请使用 user 模块的 Service 接口。
 */
public interface UserMapper extends BaseMapper<User> {

    /** 以悲观排他锁读取用户行；关注/注销等需要跨行更新计数的路径统一按 ID 升序加锁。 */
    @Select("SELECT * FROM t_user WHERE id = #{userId} AND deleted = 0 FOR UPDATE")
    User selectByIdForUpdate(@Param("userId") Long userId);

    /** 注册撞唯一键后的锁定读：RR 快照看不到并发赢家，必须用当前读确认冲突键。 */
    @Select("SELECT id FROM t_user WHERE username = #{username} AND deleted = 0 LIMIT 1 FOR UPDATE")
    Long selectIdByUsernameForUpdate(@Param("username") String username);

    /** 注册撞唯一键后的锁定读：确认 email 是否已存在。 */
    @Select("SELECT id FROM t_user WHERE email = #{email} AND deleted = 0 LIMIT 1 FOR UPDATE")
    Long selectIdByEmailForUpdate(@Param("email") String email);

    /** 注册撞唯一键后的锁定读：确认 phone 是否已存在。 */
    @Select("SELECT id FROM t_user WHERE phone = #{phone} AND deleted = 0 LIMIT 1 FOR UPDATE")
    Long selectIdByPhoneForUpdate(@Param("phone") String phone);

    /**
     * 数据库时钟（毫秒精度），投影事件版本号的统一基准。
     *
     * <p>多实例部署时各节点 JVM 时钟存在漂移：时钟慢的节点后更新却产出更小的
     * {@code version}，被 content 侧 {@code updateIfNewer} 的 {@code version <}
     * 条件丢弃，投影会永久停在旧状态（P1-3）。
     *
     * <p>刻意用 {@code CURRENT_TIMESTAMP(3)} 而不是 {@code UNIX_TIMESTAMP()}：
     * 后者在 H2 {@code MODE=MySQL} 下只有秒级精度，会把毫秒冲突放大成整秒丢更新。
     */
    @Select("SELECT CURRENT_TIMESTAMP(3)")
    LocalDateTime selectCurrentTimestamp();

    /**
     * 兜底清扫：取一批已到期封禁用户 ID。
     *
     * <p>游标推进（{@code id > afterId} + {@code ORDER BY id}）而不是 OFFSET：清扫任务只处理
     * 「仍是 BANNED」的行，成功处理后该行就退出结果集，但处理失败的坏行会一直留在结果集里。
     * 若用「每次从头 LIMIT」，只要最前面几条持续失败，后面永远轮不到（饥饿）；
     * 游标保证每轮都在推进，坏行由单条 try/catch 隔离并计入错误指标。
     *
     * @param afterId 上一批最后一条的 id（首轮传 0）
     */
    @Select("""
            SELECT id FROM t_user
            WHERE status = 'BANNED' AND banned_until IS NOT NULL AND banned_until <= #{now}
              AND deleted = 0 AND id > #{afterId}
            ORDER BY id
            LIMIT #{limit}
            """)
    List<Long> selectExpiredBanIds(@Param("now") LocalDateTime now,
                                   @Param("afterId") long afterId,
                                   @Param("limit") int limit);

    /**
     * 兜底清扫：取一批已到期禁言用户 ID。
     *
     * <p>只扫 {@code status = 'ACTIVE'}：被封禁 / 停用的账号不允许同时持有禁言（状态互斥由
     * {@code UserServiceImpl.mute} 保证），历史脏数据由解封时顺带清空 {@code muted_until} 自愈，
     * 因此这里不必也不应该把 BANNED 用户纳入解除范围——否则会误清封禁的 punish_reason。
     *
     * <p>走 {@code idx_user_muted_until}（V41）单列范围索引：正常用户 {@code muted_until} 全为 NULL，
     * 选择性极高。
     */
    @Select("""
            SELECT id FROM t_user
            WHERE status = 'ACTIVE' AND muted_until IS NOT NULL AND muted_until <= #{now}
              AND deleted = 0 AND id > #{afterId}
            ORDER BY id
            LIMIT #{limit}
            """)
    List<Long> selectExpiredMuteIds(@Param("now") LocalDateTime now,
                                    @Param("afterId") long afterId,
                                    @Param("limit") int limit);

    /**
     * 原子调整发帖数（delta 可正可负，结果不为负）。
     * 使用数据库原子 UPDATE，避免“读-改-写”在并发下的覆盖丢失。
     */
    @Update("UPDATE t_user SET post_count = GREATEST(post_count + #{delta}, 0) WHERE id = #{userId}")
    int adjustPostCount(@Param("userId") Long userId, @Param("delta") int delta);

    /**
     * 原子调整获赞数（delta 可正可负，结果不为负）。
     * 取消点赞时同样走这条 SQL，因此用户获赞数不会因并发取消而变成负数。
     */
    @Update("UPDATE t_user SET like_received_count = GREATEST(like_received_count + #{delta}, 0) WHERE id = #{userId}")
    int adjustLikeReceivedCount(@Param("userId") Long userId, @Param("delta") int delta);

    /** 原子调整回答数（问答域：回答 +1 / 删除回答 -1，结果不为负） */
    @Update("UPDATE t_user SET answer_count = GREATEST(answer_count + #{delta}, 0) WHERE id = #{userId}")
    int adjustAnswerCount(@Param("userId") Long userId, @Param("delta") int delta);

    /**
     * 原子调整「被采纳回答数」（内容域采纳链路：被采纳 +1 / 切换采纳或删除已采纳回答 -1）。
     *
     * <p>与 answer_count 同口径：{@code GREATEST(..., 0)} 保证并发取消 / 重复消息不会出现负数。
     */
    @Update("UPDATE t_user SET accepted_answer_count = GREATEST(accepted_answer_count + #{delta}, 0) "
            + "WHERE id = #{userId}")
    int adjustAcceptedAnswerCount(@Param("userId") Long userId, @Param("delta") int delta);

    /** 原子调整提问数（问答域：提问 +1 / 删除问题 -1，结果不为负） */
    @Update("UPDATE t_user SET question_count = GREATEST(question_count + #{delta}, 0) WHERE id = #{userId}")
    int adjustQuestionCount(@Param("userId") Long userId, @Param("delta") int delta);

    /** 原子调整粉丝数（被关注 +1 / 取消关注 -1，结果不为负） */
    @Update("UPDATE t_user SET follower_count = GREATEST(follower_count + #{delta}, 0) WHERE id = #{userId}")
    int adjustFollowerCount(@Param("userId") Long userId, @Param("delta") int delta);

    /** 原子调整关注数（关注 +1 / 取消关注 -1，结果不为负） */
    @Update("UPDATE t_user SET following_count = GREATEST(following_count + #{delta}, 0) WHERE id = #{userId}")
    int adjustFollowingCount(@Param("userId") Long userId, @Param("delta") int delta);

    /** 注销清理专用：对方粉丝计数 -1（GREATEST 防负数；对方用户行必然存活）。 */
    @Update("UPDATE t_user SET follower_count = GREATEST(follower_count - 1, 0) WHERE id = #{userId}")
    int decrementFollowerCount(@Param("userId") Long userId);

    /** 注销清理专用：对方关注计数 -1（GREATEST 防负数；对方用户行必然存活）。 */
    @Update("UPDATE t_user SET following_count = GREATEST(following_count - 1, 0) WHERE id = #{userId}")
    int decrementFollowingCount(@Param("userId") Long userId);

    /**
     * 注销匿名化：先清 PII 并释放唯一键，再由调用方在同一事务里逻辑删除。
     * V1 限定 password_hash NOT NULL，因此置空串；登录匹配空串必然失败。
     * 原生 UPDATE 不携带 @TableLogic 过滤，这里显式要求行仍存活。
     *
     * <p>除 PII 外还必须复位「权限 / 状态 / 认证痕迹」：脱敏后的行若保留
     * {@code role=ADMIN|MODERATOR}、{@code status=ACTIVE}、{@code email_verified_at} 或
     * {@code deletion_frozen_at}，等于留下一个可被误用的高权限残留账号（或让下游把已注销用户
     * 当成「仍在注销冻结期」而反复走确认流程）。
     */
    @Update("UPDATE t_user SET email = NULL, phone = NULL, "
            + "totp_secret = NULL, totp_enabled_at = NULL, totp_last_used_step = NULL, "
            + "totp_required = 0, "
            + "avatar_url = NULL, bio = NULL, password_hash = '', nickname = '已注销用户', "
            + "username = CONCAT('deleted_', #{userId}), "
            + "banned_until = NULL, muted_until = NULL, punish_reason = NULL, "
            + "email_verified_at = NULL, role = 'USER', status = 'DISABLED', deletion_frozen_at = NULL, "
            + "post_count = 0, answer_count = 0, accepted_answer_count = 0, "
            + "question_count = 0, like_received_count = 0, "
            + "follower_count = 0, following_count = 0, reputation = 0 "
            + "WHERE id = #{userId} AND deleted = 0")
    int anonymizeForDeletion(@Param("userId") Long userId);

    /**
     * 注销冻结（V54）：ACTIVE → DISABLED 并打上注销冻结标记，返回 0 = 账号已不在 ACTIVE。
     *
     * <p>用条件更新而不是「先读后写」：并发 confirm 时只有一个请求能把账号从 ACTIVE 推进到冻结态，
     * 其余请求拿到 0 后重读即可判断是「已被并发冻结」还是「账号已被停用 / 封禁 / 注销」。
     *
     * <p>调用方必须在<b>同一事务</b>内立刻吊销全部令牌：本方法只改状态，
     * 而已经签发出去的 access token 仍能用满一个生命周期，只有用户级 min_iat 才能立刻作废。
     */
    @Update("UPDATE t_user SET status = 'DISABLED', deletion_frozen_at = #{now}, "
            + "banned_until = NULL, muted_until = NULL, punish_reason = #{reason} "
            + "WHERE id = #{userId} AND status = 'ACTIVE' AND deleted = 0")
    int freezeForDeletion(@Param("userId") Long userId, @Param("now") LocalDateTime now,
                          @Param("reason") String reason);

    /**
     * 声望旧值（FOR UPDATE 行锁，必须在事务内调用；用户不存在/已注销返回 null）。
     * 锁顺序约定：每个业务流先改业务行、最后改用户行——禁止在持有用户行锁时回头更新业务行。
     */
    @Select("SELECT reputation FROM t_user WHERE id = #{userId} AND deleted = 0 FOR UPDATE")
    Integer selectReputationForUpdate(@Param("userId") Long userId);

    /**
     * 原子设置初始密码：仅当账号当前未设置密码（password_hash 为空串或 NULL）且存活时生效。
     * 避免并发调用「设置初始密码」覆盖已存在密码。
     */
    @Update("UPDATE t_user SET password_hash = #{passwordHash} "
            + "WHERE id = #{userId} AND deleted = 0 AND (password_hash = '' OR password_hash IS NULL)")
    int setInitialPasswordHash(@Param("userId") Long userId, @Param("passwordHash") String passwordHash);

    /**
     * 声望累加（正向递增直接原子更新无需 FOR UPDATE；负向扣减由 UserServiceImpl 先行锁定并按 0 下限截断）。
     */
    @Update("UPDATE t_user SET reputation = reputation + #{delta} WHERE id = #{userId} AND deleted = 0")
    int adjustReputation(@Param("userId") Long userId, @Param("delta") int delta);

    /**
     * 锁定读全部存活 ACTIVE ADMIN 的 ID（降级最后一名管理员前的守卫）。
     *
     * <p>返回 ID 列表而非 {@code COUNT(*) FOR UPDATE}：聚合 + FOR UPDATE 在 H2 与 MySQL 上的
     * 加锁语义不一致，逐行锁定读在两边行为一致且同样阻止并发创建 / 恢复 ADMIN 的竞态窗口。
     * 必须在事务内调用（角色变更已持有目标行锁后执行，锁序为「目标行 → ADMIN 集合」升序无回环）。
     */
    @Select("SELECT id FROM t_user WHERE role = 'ADMIN' AND status = 'ACTIVE' AND deleted = 0 FOR UPDATE")
    List<Long> selectActiveAdminIdsForUpdate();

    // ===== 用户搜索（content-service 搜索迁入：用户数据的所有者负责查询） =====

    /**
     * 用户搜索计数：只统计存活且 ACTIVE 的用户；{@code excludeUserIds} 为双向拉黑过滤。
     *
     * <p>多词语义与内容域历史口径一致：每个 pattern 都必须命中 username 或 nickname（逐词 AND、词内 OR）。
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_user
            WHERE deleted = 0 AND status = 'ACTIVE'
              AND
              <foreach collection="patterns" item="pattern" separator=" AND ">
                (username LIKE #{pattern} OR nickname LIKE #{pattern})
              </foreach>
            <if test="excludeUserIds != null and excludeUserIds.size() > 0">
              AND id NOT IN
              <foreach collection="excludeUserIds" item="excludeId" open="(" separator="," close=")">
                #{excludeId}
              </foreach>
            </if>
            </script>
            """)
    int countSearchUsers(@Param("patterns") List<String> patterns,
                         @Param("excludeUserIds") List<Long> excludeUserIds);

    /**
     * 用户搜索分页：排序口径与内容域历史实现逐字一致
     * （hot → reputation DESC；latest → created_at DESC；其余 → 精确匹配 / 前缀 / 声望）。
     */
    @Select("""
            <script>
            SELECT id, username, nickname, avatar_url, role, bio, created_at, reputation
            FROM t_user
            WHERE deleted = 0 AND status = 'ACTIVE'
              AND
              <foreach collection="patterns" item="pattern" separator=" AND ">
                (username LIKE #{pattern} OR nickname LIKE #{pattern})
              </foreach>
            <if test="excludeUserIds != null and excludeUserIds.size() > 0">
              AND id NOT IN
              <foreach collection="excludeUserIds" item="excludeId" open="(" separator="," close=")">
                #{excludeId}
              </foreach>
            </if>
            <choose>
              <when test="sort == 'hot'">ORDER BY reputation DESC, id DESC</when>
              <when test="sort == 'latest'">ORDER BY created_at DESC, id DESC</when>
              <otherwise>ORDER BY (username = #{q}) DESC, (username LIKE #{prefix}) DESC, reputation DESC, id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<User> searchActiveUsers(@Param("q") String q,
                                 @Param("prefix") String prefix,
                                 @Param("patterns") List<String> patterns,
                                 @Param("sort") String sort,
                                 @Param("offset") int offset,
                                 @Param("limit") int limit,
                                 @Param("excludeUserIds") List<Long> excludeUserIds);

    /** 搜索联想：精确用户名 → 前缀 → 声望，最多 10 条 */
    @Select("""
            <script>
            SELECT id, username, nickname, avatar_url, role, bio, created_at, reputation
            FROM t_user
            WHERE deleted = 0 AND status = 'ACTIVE'
              AND (username LIKE #{pattern} OR nickname LIKE #{pattern})
            <if test="excludeUserIds != null and excludeUserIds.size() > 0">
              AND id NOT IN
              <foreach collection="excludeUserIds" item="excludeId" open="(" separator="," close=")">
                #{excludeId}
              </foreach>
            </if>
            ORDER BY (username = #{q}) DESC, (username LIKE #{prefix}) DESC, reputation DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<User> suggestActiveUsers(@Param("q") String q,
                                  @Param("prefix") String prefix,
                                  @Param("pattern") String pattern,
                                  @Param("limit") int limit,
                                  @Param("excludeUserIds") List<Long> excludeUserIds);

    /** 全量投影回填游标：按 id 升序分页（只导出未注销用户，注销由事件覆盖） */
    @Select("""
            SELECT * FROM t_user
            WHERE id > #{afterId} AND deleted = 0
            ORDER BY id
            LIMIT #{limit}
            """)
    List<User> selectProjectionPage(@Param("afterId") long afterId, @Param("limit") int limit);
}
