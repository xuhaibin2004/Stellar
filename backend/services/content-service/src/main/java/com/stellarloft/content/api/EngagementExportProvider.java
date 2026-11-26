package com.stellarloft.content.api;

import com.stellarloft.identity.api.AccountExportPartitionProvider;
import com.stellarloft.content.map.EngagementExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=70）：用户点赞与收藏（engagement）。 */
@Component
@RequiredArgsConstructor
public class EngagementExportProvider implements AccountExportPartitionProvider {

    private final EngagementExportMapper engagementExportMapper;

    @Override
    public String partition() {
        return "engagement";
    }

    @Override
    public int order() {
        return 70;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return engagementExportMapper.engagement(userId);
    }
}