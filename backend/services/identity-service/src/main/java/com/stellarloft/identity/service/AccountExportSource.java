package com.stellarloft.identity.service;

import com.stellarloft.identity.api.AccountExportPartition;

import java.util.List;

/** 账号导出数据源：本地 JVM 或远端服务，统一返回若干分区。 */
public interface AccountExportSource {

    List<AccountExportPartition> export(Long userId);
}
