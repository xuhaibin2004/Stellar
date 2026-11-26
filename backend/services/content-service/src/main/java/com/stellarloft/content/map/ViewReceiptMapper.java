package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface ViewReceiptMapper {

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
