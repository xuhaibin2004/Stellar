package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.map.AccountExportArchiveMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcExportArchiveStoreTest {

    private final AccountExportArchiveMapper mapper = mock(AccountExportArchiveMapper.class);
    private final JdbcExportArchiveStore store = new JdbcExportArchiveStore(mapper);

    @Test
    void saveFindAndDeleteDelegateToMapper() {
        byte[] bytes = {1, 2, 3};
        when(mapper.findContent(9L)).thenReturn(bytes);

        store.save(9L, 7L, bytes);
        assertThat(store.find(9L)).containsExactly(1, 2, 3);
        store.delete(9L);

        verify(mapper).insert(9L, 7L, bytes, 3L);
        verify(mapper).delete(9L);
    }
}
