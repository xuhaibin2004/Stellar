package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.vo.BadgeHolderCount;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 用户徽章 Mapper。仅 user 模块内部使用。
 */
public interface UserBadgeMapper extends BaseMapper<UserBadge> {

    /** 单枚徽章的持有人数（删除徽章前的守卫：已有持有者只许停用不许删） */
    @Select("SELECT COUNT(*) FROM t_user_badge WHERE badge_id = #{badgeId}")
    long countHolders(@Param("badgeId") Long badgeId);

    /** 全部徽章的持有人数（一次 GROUP BY 组装后台列表的 holderCount，禁止 N+1） */
    @Select("SELECT badge_id AS badgeId, COUNT(*) AS holders FROM t_user_badge GROUP BY badge_id")
    List<BadgeHolderCount> countHoldersByBadge();
}
