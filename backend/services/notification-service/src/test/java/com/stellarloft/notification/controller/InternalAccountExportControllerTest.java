package com.stellarloft.notification.controller;

import com.stellarloft.identity.api.AccountExportBundle;
import com.stellarloft.identity.api.AccountExportPartitionProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InternalAccountExportControllerTest {

    @Test
    void returnsMessagesAndNotifications() {
        AccountExportPartitionProvider messages = mock(AccountExportPartitionProvider.class);
        when(messages.partition()).thenReturn("messages");
        when(messages.order()).thenReturn(80);
        when(messages.export(7L)).thenReturn(List.of());
        AccountExportPartitionProvider notifications = mock(AccountExportPartitionProvider.class);
        when(notifications.partition()).thenReturn("notifications");
        when(notifications.order()).thenReturn(90);
        when(notifications.export(7L)).thenReturn(List.of());

        InternalAccountExportController controller =
                new InternalAccountExportController(List.of(notifications, messages));
        AccountExportBundle bundle = controller.export(7L).data();

        assertThat(bundle.partitions()).extracting(p -> p.partition())
                .containsExactly("messages", "notifications");
    }
}
