package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.map.AccountExportArchiveMapper;
import com.stellarloft.identity.service.ExportArchiveStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** MySQL 归档实现：任意 identity 实例读取同一份 ZIP。 */
@Component
@RequiredArgsConstructor
public class JdbcExportArchiveStore implements ExportArchiveStore {

    private final AccountExportArchiveMapper mapper;

    @Override
    public void save(Long exportId, Long userId, byte[] content) {
        mapper.insert(exportId, userId, content, content.length);
    }

    @Override
    public byte[] find(Long exportId) {
        return mapper.findContent(exportId);
    }

    @Override
    public void delete(Long exportId) {
        mapper.delete(exportId);
    }

    @Override
    public void deleteByUser(Long userId) {
        mapper.deleteByUser(userId);
    }
}
