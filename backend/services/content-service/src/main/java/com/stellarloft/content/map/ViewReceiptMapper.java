package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Delete;

public interface ViewReceiptMapper {

    @Delete("DELETE FROM t_view_flush_receipt WHERE created_at < #{before} LIMIT #{limit}")
    int deleteBefore(@Param("before") java.time.LocalDateTime before, @Param("limit") int limit);

    @Insert("""
            INSERT IGNORE INTO t_view_flush_receipt
                (receipt_token, content_type, content_id, delta, created_at, applied_at)
            VALUES (#{token}, #{type}, #{contentId}, #{delta}, #{createdAt}, #{createdAt})
            """)
    int insertIgnore(@Param("token") String token,
                     @Param("type") String type,
                     @Param("contentId") long contentId,
                     @Param("delta") long delta,
                     @Param("createdAt") java.time.LocalDateTime createdAt);
}
