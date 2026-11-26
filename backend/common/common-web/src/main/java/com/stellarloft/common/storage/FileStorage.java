package com.stellarloft.common.storage;

import java.io.InputStream;

/**
 * 文件存储抽象：本轮只实现本地磁盘（LocalFileStorage），后续可替换为 MinIO/OSS。
 */
public interface FileStorage {

    /**
     * 保存文件。
     *
     * @param category    业务目录（如 avatars，或 posts/2026/11），必须是存储根下的相对路径
     * @param filename    服务端生成的文件名（UUID + 扩展名），必须是单段文件名，不能含路径分隔符
     * @param inputStream 文件内容
     * @param size        文件大小（字节）
     * @return 可公开访问的相对路径，如 /uploads/avatars/xxx.png
     */
    String save(String category, String filename, InputStream inputStream, long size);

    /**
     * 删除 {@link #save} 返回的公开相对路径对应的文件。
     *
     * <p>实现必须只允许删除存储根目录内的文件；文件不存在、路径非法或不是本地
     * {@code /uploads/...} 路径时按成功处理（幂等）。
     *
     * @param publicPath 形如 {@code /uploads/avatars/xxx.png} 的相对路径
     */
    void delete(String publicPath);
}
