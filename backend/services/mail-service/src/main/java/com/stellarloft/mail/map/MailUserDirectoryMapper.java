package com.stellarloft.mail.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Optional;

/**
 * 邮件服务对核心用户表的只读目录查询（D3）。
 *
 * <p>过渡期共库白名单 Mapper（见 backend/README）；严禁任何 INSERT / UPDATE / DELETE 语句，
 * 邮箱字段只用于发信，不得通过公开 API 返回。
 */
@Mapper
public interface MailUserDirectoryMapper {

    @Select("""
            SELECT username, email, nickname
            FROM t_user
            WHERE id = #{userId} AND deleted = 0
            """)
    MailUserView selectActiveById(@Param("userId") Long userId);

    default Optional<MailUserView> findById(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(selectActiveById(userId));
    }
}
