package com.stellarloft.content.api;

import com.stellarloft.identity.api.AccountExportPartitionProvider;
import com.stellarloft.content.map.CommentExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=50）：用户三类评论（comments）。 */
@Component
@RequiredArgsConstructor
public class CommentExportProvider implements AccountExportPartitionProvider {

    private final CommentExportMapper commentExportMapper;

    @Override
    public String partition() {
        return "comments";
    }

    @Override
    public int order() {
        return 50;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return commentExportMapper.comments(userId);
    }
}