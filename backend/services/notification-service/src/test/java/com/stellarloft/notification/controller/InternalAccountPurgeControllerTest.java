package com.stellarloft.notification.controller;

import com.stellarloft.notification.service.NotificationAccountPurgeService;
import com.stellarloft.notification.service.NotificationStreamService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class InternalAccountPurgeControllerTest {

    private final NotificationAccountPurgeService purgeService = mock(NotificationAccountPurgeService.class);
    private final NotificationStreamService streamService = mock(NotificationStreamService.class);
    private final InternalAccountPurgeController controller =
            new InternalAccountPurgeController(purgeService, streamService);

    @Test
    void disconnectClosesUserStream() {
        assertThat(controller.disconnect(7L).code()).isZero();

        verify(streamService).disconnect(7L);
    }
}
