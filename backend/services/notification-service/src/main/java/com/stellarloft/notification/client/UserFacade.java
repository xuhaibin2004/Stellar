package com.stellarloft.notification.client;

import com.stellarloft.identity.api.UserBrief;

import java.util.Collection;
import java.util.Map;

/** 通知服务对身份服务的只读契约（迁移期本地声明，后续由 Feign 实现）。 */
public interface UserFacade {

    Map<Long, UserBrief> findBriefs(Collection<Long> ids);

    Map<Long, UserBrief> requireBriefs(Collection<Long> ids);

    UserBrief requireActiveUser(Long userId);

    void assertCanCreateContent(Long userId);
}
