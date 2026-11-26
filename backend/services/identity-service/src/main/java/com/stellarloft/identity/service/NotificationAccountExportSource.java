package com.stellarloft.identity.service;

import com.stellarloft.identity.api.AccountExportBundle;
import com.stellarloft.identity.api.AccountExportPartition;
import com.stellarloft.identity.client.NotificationAccountClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** notification-service 导出源。 */
@Component
@RequiredArgsConstructor
public class NotificationAccountExportSource implements AccountExportSource {

    private final NotificationAccountClient client;

    @Override
    public List<AccountExportPartition> export(Long userId) {
        AccountExportBundle bundle = client.export(userId);
        return bundle == null || bundle.partitions() == null ? List.of() : bundle.partitions();
    }
}
