package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 用户上传文件归属登记（identity 侧头像）。 */
@Mapper
public interface UserUploadMapper {

    @Insert("""
            INSERT INTO t_user_upload (id, user_id, service, path, created_at)
            VALUES (#{id}, #{userId}, #{service}, #{path}, NOW())
            """)
    int insert(@Param("id") Long id,
               @Param("userId") Long userId,
               @Param("service") String service,
               @Param("path") String path);

    @Select("SELECT path FROM t_user_upload WHERE user_id = #{userId} AND service = #{service}")
    List<String> findPaths(@Param("userId") Long userId, @Param("service") String service);

    @Delete("DELETE FROM t_user_upload WHERE user_id = #{userId} AND service = #{service}")
    int deleteByUser(@Param("userId") Long userId, @Param("service") String service);

    @Delete("DELETE FROM t_user_upload WHERE user_id = #{userId} AND service = #{service} AND path = #{path}")
    int deleteByPath(@Param("userId") Long userId,
                     @Param("service") String service,
                     @Param("path") String path);
}
