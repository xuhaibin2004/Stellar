package com.stellarloft.notification.api;

import com.stellarloft.identity.api.AccountExportPartitionProvider;
import com.stellarloft.notification.map.NotificationExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=90）：用户通知（notifications）。 */
@Component
@RequiredArgsConstructor
public class NotificationExportProvider implements AccountExportPartitionProvider {

    private final NotificationExportMapper notificationExportMapper;

    @Override
    public String partition() {
        return "notifications";
    }

    @Override
    public int order() {
        return 90;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return notificationExportMapper.notifications(userId);
    }
}