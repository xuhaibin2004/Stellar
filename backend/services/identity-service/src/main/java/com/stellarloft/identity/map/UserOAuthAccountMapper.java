package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.identity.entity.UserOAuthAccount;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 用户第三方 OAuth 绑定表 Mapper。
 */
public interface UserOAuthAccountMapper extends BaseMapper<UserOAuthAccount> {

    @Select("SELECT * FROM t_user_oauth_account WHERE provider = #{provider} AND provider_user_id = #{providerUserId} LIMIT 1")
    UserOAuthAccount selectByProviderAndUid(@Param("provider") String provider,
                                            @Param("providerUserId") String providerUserId);

    @Select("SELECT * FROM t_user_oauth_account WHERE user_id = #{userId} AND provider = #{provider} LIMIT 1")
    UserOAuthAccount selectByUserAndProvider(@Param("userId") Long userId,
                                             @Param("provider") String provider);

    @Select("SELECT * FROM t_user_oauth_account WHERE user_id = #{userId} AND provider = #{provider} LIMIT 1 FOR UPDATE")
    UserOAuthAccount selectByUserAndProviderForUpdate(@Param("userId") Long userId,
                                                      @Param("provider") String provider);

    @Select("""
            SELECT * FROM t_user_oauth_account
            WHERE provider = #{provider} AND provider_user_id = #{providerUserId}
            LIMIT 1 FOR UPDATE
            """)
    UserOAuthAccount selectByProviderAndUidForUpdate(@Param("provider") String provider,
                                                     @Param("providerUserId") String providerUserId);

    @Select("SELECT * FROM t_user_oauth_account WHERE user_id = #{userId} ORDER BY created_at ASC, id ASC")
    List<UserOAuthAccount> selectByUserId(@Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM t_user_oauth_account WHERE user_id = #{userId} AND provider <> #{excludedProvider}")
    int countOtherBindings(@Param("userId") Long userId, @Param("excludedProvider") String excludedProvider);

    @Delete("DELETE FROM t_user_oauth_account WHERE user_id = #{userId} AND provider = #{provider}")
    int deleteByUserAndProvider(@Param("userId") Long userId, @Param("provider") String provider);

    @Delete("DELETE FROM t_user_oauth_account WHERE user_id = #{userId}")
    int deleteByUserId(@Param("userId") Long userId);
}
