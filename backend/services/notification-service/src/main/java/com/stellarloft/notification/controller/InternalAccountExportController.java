package com.stellarloft.notification.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.api.AccountExportBundle;
import com.stellarloft.identity.api.AccountExportPartition;
import com.stellarloft.identity.api.AccountExportPartitionProvider;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;

/** 通知域账号导出内部 RPC：identity 聚合 messages / notifications 两个分区。 */
@Hidden
@RestController
@RequestMapping("/internal/account-export")
public class InternalAccountExportController {

    private final List<AccountExportPartitionProvider> providers;

    public InternalAccountExportController(List<AccountExportPartitionProvider> providers) {
        this.providers = providers.stream()
                .sorted(Comparator.comparingInt(AccountExportPartitionProvider::order))
                .toList();
    }

    @GetMapping("/{userId}")
    public ApiResponse<AccountExportBundle> export(@PathVariable Long userId) {
        List<AccountExportPartition> partitions = providers.stream()
                .map(provider -> new AccountExportPartition(
                        provider.partition(), provider.order(), provider.export(userId)))
                .toList();
        return ApiResponse.ok(new AccountExportBundle(partitions));
    }
}
