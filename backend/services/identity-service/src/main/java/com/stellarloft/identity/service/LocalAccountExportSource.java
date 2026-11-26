package com.stellarloft.identity.service;

import com.stellarloft.identity.api.AccountExportPartition;
import com.stellarloft.identity.api.AccountExportPartitionProvider;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/** identity 本地导出源（profile / reputation）。 */
@Component
public class LocalAccountExportSource implements AccountExportSource {

    private final List<AccountExportPartitionProvider> providers;

    public LocalAccountExportSource(List<AccountExportPartitionProvider> providers) {
        this.providers = providers.stream()
                .sorted(Comparator.comparingInt(AccountExportPartitionProvider::order))
                .toList();
    }

    @Override
    public List<AccountExportPartition> export(Long userId) {
        return providers.stream()
                .map(provider -> new AccountExportPartition(
                        provider.partition(), provider.order(), provider.export(userId)))
                .toList();
    }
}
