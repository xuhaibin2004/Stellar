package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.client.ContentAccountClient;
import com.stellarloft.identity.client.GovernanceAccountClient;
import com.stellarloft.identity.client.NotificationAccountClient;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountRemoteDataPurgerTest {

    private final AccountMailClient mailClient = mock(AccountMailClient.class);
    private final NotificationAccountClient notificationClient = mock(NotificationAccountClient.class);
    private final GovernanceAccountClient governanceClient = mock(GovernanceAccountClient.class);
    private final ContentAccountClient contentClient = mock(ContentAccountClient.class);
    private final AccountRemoteDataPurger purger =
            new AccountRemoteDataPurger(mailClient, notificationClient, governanceClient, contentClient);

    @Test
    void purgesMailThenNotificationThenGovernanceThenContent() {
        ContentPurgeResult result = new ContentPurgeResult(0, 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        when(contentClient.purge(7L)).thenReturn(result);

        purger.purge(7L);

        InOrder order = inOrder(mailClient, notificationClient, governanceClient, contentClient);
        order.verify(mailClient).deleteUserMailData(7L);
        order.verify(notificationClient).purge(7L);
        order.verify(governanceClient).purgeAnnouncementData(7L);
        order.verify(contentClient).purge(7L);
    }

    @Test
    void mailFailureAbortsBeforeOtherServices() {
        org.mockito.Mockito.doThrow(new BizException(
                        com.stellarloft.common.api.ErrorCode.INTERNAL_ERROR, "mail down"))
                .when(mailClient).deleteUserMailData(7L);

        assertThatThrownBy(() -> purger.purge(7L)).isInstanceOf(BizException.class);

        verify(notificationClient, never()).purge(7L);
        verify(governanceClient, never()).purgeAnnouncementData(7L);
        verify(contentClient, never()).purge(7L);
    }

    @Test
    void governanceFailureAbortsBeforeContent() {
        org.mockito.Mockito.doThrow(new BizException(
                        com.stellarloft.common.api.ErrorCode.INTERNAL_ERROR, "governance down"))
                .when(governanceClient).purgeAnnouncementData(7L);

        assertThatThrownBy(() -> purger.purge(7L)).isInstanceOf(BizException.class);

        verify(contentClient, never()).purge(7L);
    }
}
