package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.UserToken;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 用户刷新令牌 Mapper。
 *
 * <p>两条清理 SQL 服务于定时任务：过期记录与已吊销记录都只用于审计取证，
 * 保留期一过就没有价值，留着只会让 t_user_token 无限膨胀、拖慢
 * {@code (user_id, revoked_at, expires_at)} 上的查询。
 */
public interface UserTokenMapper extends BaseMapper<UserToken> {

    /** 删除 {@code before} 之前就已过期的令牌，单批限量。 */
    @Delete("DELETE FROM t_user_token WHERE expires_at < #{before} ORDER BY id LIMIT #{batchSize}")
    int deleteExpired(@Param("before") LocalDateTime before, @Param("batchSize") int batchSize);

    /** 删除 {@code before} 之前就已吊销的令牌（只删已吊销的，不影响仍在有效期内的活跃会话）。 */
    @Delete("DELETE FROM t_user_token WHERE revoked_at IS NOT NULL AND revoked_at < #{before} "
            + "ORDER BY id LIMIT #{batchSize}")
    int deleteRevoked(@Param("before") LocalDateTime before, @Param("batchSize") int batchSize);
}
