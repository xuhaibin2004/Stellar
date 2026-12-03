package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.client.ContentAccountClient;
import com.stellarloft.identity.client.GovernanceAccountClient;
import com.stellarloft.identity.client.NotificationAccountClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 跨服务注销清理编排：mail → notification → governance → content，全部成功才进入 identity 本地阶段。
 * content 放在最后：其返回的计数/声望修正要在本地事务中回写。
 * 远端接口必须幂等，失败时用户可用同一 token 重试。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountRemoteDataPurger {

    private final AccountMailClient mailClient;
    private final NotificationAccountClient notificationClient;
    private final GovernanceAccountClient governanceClient;
    private final ContentAccountClient contentClient;

    public ContentPurgeResult purge(Long userId) {
        try {
            mailClient.deleteUserMailData(userId);
        } catch (Exception e) {
            throw fail("mail", userId, e);
        }
        try {
            notificationClient.purge(userId);
        } catch (Exception e) {
            throw fail("notification", userId, e);
        }
        try {
            governanceClient.purgeAnnouncementData(userId);
            // 同一 try 块内顺序调用：两者均按 userId 幂等，任一失败都用同一 token 重试安全
            governanceClient.purgeAppealData(userId);
        } catch (Exception e) {
            throw fail("governance", userId, e);
        }
        try {
            return contentClient.purge(userId);
        } catch (Exception e) {
            throw fail("content", userId, e);
        }
    }

    private static BizException fail(String service, Long userId, Exception e) {
        log.warn("账号注销远端清理失败: service={}, userId={}, err={}",
                service, userId, e.getClass().getSimpleName());
        return new BizException(ErrorCode.INTERNAL_ERROR, "账号数据清理未完成，请稍后重试");
    }
}
