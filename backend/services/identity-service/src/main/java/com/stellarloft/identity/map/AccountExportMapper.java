package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.AccountExport;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** 导出任务 Mapper。状态迁移全部用条件 UPDATE，防止异步双跑。 */
public interface AccountExportMapper extends BaseMapper<AccountExport> {

    /** 抢占：PENDING → RUNNING；返回 0 表示已被其他线程处理。 */
    @Update("UPDATE t_account_export SET status = 'RUNNING' WHERE id = #{id} AND status = 'PENDING'")
    int markRunning(@Param("id") Long id);

    /** 只允许 RUNNING → COMPLETED；文件字段仅在抢占成功后落库。 */
    @Update("UPDATE t_account_export SET status = 'COMPLETED', file_path = #{filePath,jdbcType=VARCHAR}, "
            + "file_size = #{fileSize}, completed_at = #{now} WHERE id = #{id} AND status = 'RUNNING'")
    int markCompleted(@Param("id") Long id, @Param("filePath") String filePath,
                      @Param("fileSize") Long fileSize, @Param("now") LocalDateTime now);

    /** 只允许 RUNNING → FAILED；错误已由调用方脱敏截断。 */
    @Update("UPDATE t_account_export SET status = 'FAILED', error = #{error}, completed_at = #{now} "
            + "WHERE id = #{id} AND status = 'RUNNING'")
    int markFailed(@Param("id") Long id, @Param("error") String error, @Param("now") LocalDateTime now);

    @Update("UPDATE t_account_export SET status = 'FAILED', error = '导出服务繁忙', completed_at = #{now} "
            + "WHERE id = #{id} AND status = 'PENDING'")
    int markRejected(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 全站过期归档清理（定时任务）。 */
    @Select("""
            SELECT * FROM t_account_export
            WHERE status = 'COMPLETED' AND created_at < #{before}
            ORDER BY created_at
            LIMIT #{limit}
            """)
    List<AccountExport> selectExpiredCompleted(@Param("before") LocalDateTime before,
                                               @Param("limit") int limit);
}
