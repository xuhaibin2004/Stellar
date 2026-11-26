package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.UserFacade;
import com.stellarloft.identity.entity.User;
import org.springframework.util.StringUtils;

import java.util.Optional;

/**
 * 用户模块的内部服务接口：在契约层 {@link UserFacade} 之上补充「返回 / 接收实体」的方法。
 *
 * <p>跨候选服务不得依赖本接口，只依赖 {@code UserFacade}；identity 内部
 * （auth / account / user）继续注入本接口。这样跨域拿到的永远是纯 DTO，实体不外泄。
 */
public interface UserService extends UserFacade {

    /** 新增用户（ID 由 MyBatis-Plus 雪花算法回填） */
    User createUser(User user);

    Optional<User> findById(Long id);

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    Optional<User> findByPhone(String phone);

    /**
     * 注册唯一键冲突后的当前读。必须在写事务内调用：REPEATABLE READ 的普通
     * {@code selectCount} 仍读事务起始快照，看不到并发赢家。
     */
    boolean existsUsernameForUpdate(String username);

    boolean existsEmailForUpdate(String email);

    boolean existsPhoneForUpdate(String phone);

    /** 仅当当前未设置密码（password_hash 为空）时写入初始密码哈希；返回是否更新成功 */
    boolean setInitialPasswordHash(Long userId, String passwordHash);

    static void requireVerifiedEmail(User user) {
        if (user == null || !StringUtils.hasText(user.getEmail()) || user.getEmailVerifiedAt() == null) {
            throw new BizException(ErrorCode.EMAIL_NOT_VERIFIED, "请先绑定并验证邮箱");
        }
    }
}
