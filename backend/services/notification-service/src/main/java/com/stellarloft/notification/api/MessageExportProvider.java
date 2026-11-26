package com.stellarloft.notification.api;

import com.stellarloft.identity.api.AccountExportPartitionProvider;
import com.stellarloft.notification.map.MessageExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=80）：用户私信会话与消息（messages）。 */
@Component
@RequiredArgsConstructor
public class MessageExportProvider implements AccountExportPartitionProvider {

    private final MessageExportMapper messageExportMapper;

    @Override
    public String partition() {
        return "messages";
    }

    @Override
    public int order() {
        return 80;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return messageExportMapper.messages(userId);
    }
}