package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.outbox.InboxGuard;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.service.AuthService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserService;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code InternalUserController} 申诉系统两个新端点的接线测试：确认按参数原样转发到
 * {@code AuthService} / {@code UserService}，不做任何额外加工。
 */
class InternalUserControllerAppealEndpointsTest {

    private final UserService userService = mock(UserService.class);
    private final AuthService authService = mock(AuthService.class);
    private final InternalUserController controller =
            new InternalUserController(userService, authService, mock(BlockService.class), mock(InboxGuard.class));

    @Test
    void verifyBannedCredentialsDelegatesToAuthService() {
        BannedAccountVerifyRequest request = new BannedAccountVerifyRequest("stellar_dev", "pwd", "1.2.3.4", "UA");
        LocalDateTime bannedUntil = LocalDateTime.of(2099, 1, 1, 0, 0);
        BannedAccountSnapshot snapshot = new BannedAccountSnapshot(7L, bannedUntil, "spam");
        when(authService.verifyBannedCredentials(request)).thenReturn(snapshot);

        ApiResponse<BannedAccountSnapshot> response = controller.verifyBannedCredentials(request);

        assertThat(response.data()).isEqualTo(snapshot);
        verify(authService).verifyBannedCredentials(request);
    }

    @Test
    void punishmentStatusDelegatesToUserServiceWithoutUsingAnyCache() {
        UserPunishmentSnapshot snapshot = new UserPunishmentSnapshot(7L, User.STATUS_BANNED,
                LocalDateTime.of(2099, 1, 1, 0, 0), null, "spam");
        when(userService.punishmentStatus(7L)).thenReturn(snapshot);

        ApiResponse<UserPunishmentSnapshot> response = controller.punishmentStatus(7L);

        assertThat(response.data()).isEqualTo(snapshot);
        verify(userService).punishmentStatus(7L);
    }
}
