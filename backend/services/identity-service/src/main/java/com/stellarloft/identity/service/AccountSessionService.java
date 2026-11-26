package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.AccountSessionListResponse;
import com.stellarloft.identity.vo.RevokeAllSessionsResponse;
import com.stellarloft.identity.vo.SessionRevokeResponse;

/** 登录设备管理：refresh token 的只读视图 + 条件吊销（154–156）。 */
public interface AccountSessionService {

    AccountSessionListResponse list(Long userId, String currentDeviceId);

    SessionRevokeResponse revoke(Long userId, Long sessionId, String currentDeviceId);

    RevokeAllSessionsResponse revokeOthers(Long userId, String currentDeviceId);
}