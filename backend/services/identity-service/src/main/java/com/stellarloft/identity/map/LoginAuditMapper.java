package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.LoginAudit;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 登录审计 Mapper。
 *
 * <p>清理用一条按时间删除的 SQL：审计表只增不查（没有对外接口），
 * 保留期一到就整段删掉，避免无限增长。
 */
public interface LoginAuditMapper extends BaseMapper<LoginAudit> {

    /** 删除 {@code before} 之前产生的审计记录（保留期由调用方决定），单批限量。 */
    @Delete("DELETE FROM t_login_audit WHERE created_at < #{before} ORDER BY id LIMIT #{batchSize}")
    int deleteOlderThan(@Param("before") LocalDateTime before, @Param("batchSize") int batchSize);
}
