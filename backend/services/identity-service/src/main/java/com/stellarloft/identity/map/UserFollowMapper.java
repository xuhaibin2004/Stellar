package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.UserFollow;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 关注关系表 Mapper。仅 user 模块内部使用。
 *
 * <p>粉丝 / 关注列表都是「按关注时间倒序分页」，用 Lambda 查询即可，无需自定义 SQL。
 */
public interface UserFollowMapper extends BaseMapper<UserFollow> {

    /**
     * 注销清理专用：在用户行锁之后用当前读重查关注关系。
     * RR 下普通 SELECT 仍读事务起始快照，看不到加锁前刚提交的并发关注。
     */
    @Select("""
            SELECT * FROM t_user_follow
            WHERE follower_id = #{userId} OR followee_id = #{userId}
            FOR UPDATE
            """)
    List<UserFollow> selectByUserForUpdate(@Param("userId") Long userId);

    /**
     * 拉黑时的双向取关专用：在用户行锁之后用当前读重查「两人之间」的关注关系（可能 0/1/2 行）。
     *
     * <p>必须是锁定读。{@code BlockServiceImpl.block} 在调用它之前已经执行过
     * {@code isBlocked}（普通一致性读），RR 下快照就此确定；若这里用普通 SELECT，
     * 会看不到「快照建立之后」提交的并发关注，造成取关漏删 + 计数错位——
     * 与 {@link #selectByUserForUpdate} 同一口径。
     */
    @Select("""
            SELECT * FROM t_user_follow
            WHERE (follower_id = #{firstId} AND followee_id = #{secondId})
               OR (follower_id = #{secondId} AND followee_id = #{firstId})
            FOR UPDATE
            """)
    List<UserFollow> selectPairForUpdate(@Param("firstId") Long firstId, @Param("secondId") Long secondId);
}
