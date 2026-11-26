package com.stellarloft.identity.service;

import org.springframework.core.io.Resource;

/** Service 与 Controller 间的下载载体；文件名不含用户名或路径。 */
public record AccountExportDownload(Resource resource, String filename, long fileSize) {
}