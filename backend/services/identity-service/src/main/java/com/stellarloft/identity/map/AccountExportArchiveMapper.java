package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 导出 ZIP 归档 Mapper（共享 MySQL，多实例可下载）。 */
@Mapper
public interface AccountExportArchiveMapper {

    @Insert("""
            INSERT INTO t_account_export_archive (export_id, user_id, content, size, created_at)
            VALUES (#{exportId}, #{userId}, #{content}, #{size}, NOW())
            """)
    int insert(@Param("exportId") Long exportId,
               @Param("userId") Long userId,
               @Param("content") byte[] content,
               @Param("size") long size);

    @Select("SELECT content FROM t_account_export_archive WHERE export_id = #{exportId}")
    byte[] findContent(@Param("exportId") Long exportId);

    @Delete("DELETE FROM t_account_export_archive WHERE export_id = #{exportId}")
    int delete(@Param("exportId") Long exportId);

    @Delete("DELETE FROM t_account_export_archive WHERE user_id = #{userId}")
    int deleteByUser(@Param("userId") Long userId);

}
