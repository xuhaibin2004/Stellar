package com.stellarloft.content.api;

import com.stellarloft.identity.api.AccountExportPartitionProvider;
import com.stellarloft.content.map.QuestionExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=30）：用户问题（questions）。 */
@Component
@RequiredArgsConstructor
public class QuestionExportProvider implements AccountExportPartitionProvider {

    private final QuestionExportMapper questionExportMapper;

    @Override
    public String partition() {
        return "questions";
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return questionExportMapper.questions(userId);
    }
}