package com.stellarloft.content.api;

import com.stellarloft.identity.api.AccountExportPartitionProvider;
import com.stellarloft.content.map.AnswerExportMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 账号导出分区提供者（order=40）：用户回答（answers）。 */
@Component
@RequiredArgsConstructor
public class AnswerExportProvider implements AccountExportPartitionProvider {

    private final AnswerExportMapper answerExportMapper;

    @Override
    public String partition() {
        return "answers";
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public List<Map<String, Object>> export(Long userId) {
        return answerExportMapper.answers(userId);
    }
}