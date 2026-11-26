package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.AccountExportRequestResponse;
import com.stellarloft.identity.vo.AccountExportStatusResponse;

/** 数据导出接口（190–192）。异步打包与注销无关，用户可随时发起。 */
public interface AccountExportService {

    AccountExportRequestResponse request(Long userId);

    AccountExportStatusResponse status(Long userId);

    AccountExportDownload download(Long userId);
}