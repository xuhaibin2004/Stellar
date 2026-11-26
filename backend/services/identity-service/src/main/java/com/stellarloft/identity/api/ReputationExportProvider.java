package com.stellarloft.identity.api;

import com.stellarloft.identity.map.UserExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=100）：用户声望流水（reputation）。 */
@Component
@RequiredArgsConstructor
public class ReputationExportProvider implements AccountExportPartitionProvider {

    private final UserExportMapper userExportMapper;

    @Override
    public String partition() {
        return "reputation";
    }

    @Override
    public int order() {
        return 100;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return userExportMapper.reputation(userId);
    }
}