package com.stellarloft.identity.api;

import com.stellarloft.identity.map.UserExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=10）：用户公开档案（profile）。 */
@Component
@RequiredArgsConstructor
public class ProfileExportProvider implements AccountExportPartitionProvider {

    private final UserExportMapper userExportMapper;

    @Override
    public String partition() {
        return "profile";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return userExportMapper.profile(userId);
    }
}