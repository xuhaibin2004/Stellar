package com.stellarloft.content.api;

import com.stellarloft.identity.api.AccountExportPartitionProvider;
import com.stellarloft.content.map.VoteExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=60）：用户四类投票（votes）。 */
@Component
@RequiredArgsConstructor
public class VoteExportProvider implements AccountExportPartitionProvider {

    private final VoteExportMapper voteExportMapper;

    @Override
    public String partition() {
        return "votes";
    }

    @Override
    public int order() {
        return 60;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return voteExportMapper.votes(userId);
    }
}