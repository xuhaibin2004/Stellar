package com.stellarloft.identity.service;

/** 导出 ZIP 归档存储抽象。 */
public interface ExportArchiveStore {

    void save(Long exportId, Long userId, byte[] content);

    byte[] find(Long exportId);

    void delete(Long exportId);

    void deleteByUser(Long userId);
}
