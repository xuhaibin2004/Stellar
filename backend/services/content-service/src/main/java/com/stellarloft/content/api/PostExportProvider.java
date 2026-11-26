package com.stellarloft.content.api;

import com.stellarloft.identity.api.AccountExportPartitionProvider;
import com.stellarloft.content.map.PostExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=20）：用户文章（posts）。 */
@Component
@RequiredArgsConstructor
public class PostExportProvider implements AccountExportPartitionProvider {

    private final PostExportMapper postExportMapper;

    @Override
    public String partition() {
        return "posts";
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return postExportMapper.posts(userId);
    }
}