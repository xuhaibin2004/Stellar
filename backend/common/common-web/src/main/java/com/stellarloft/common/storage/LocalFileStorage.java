package com.stellarloft.common.storage;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * 本地磁盘存储实现：${stellar.upload.dir}/{category}/{filename}。
 * 响应经 /uploads/** 只读静态映射对外访问；category 可含多级目录，
 * filename 必须是单段文件名，二者均做严格包含校验防路径穿越。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "stellar.upload", name = "dir")
public class LocalFileStorage implements FileStorage {

    private static final String PUBLIC_PREFIX = "/uploads/";

    private final Path baseDir;

    public LocalFileStorage(@Value("${stellar.upload.dir}") String uploadDir) {
        Path configured = Paths.get(uploadDir);
        this.baseDir = configured.toAbsolutePath().normalize();
        log.info("文件存储根目录: {}", baseDir);
        if (!configured.isAbsolute()) {
            log.warn("stellar.upload.dir 使用相对路径 {}；多实例部署必须改为所有副本共享的绝对路径", uploadDir);
        }
    }

    @Override
    public String save(String category, String filename, InputStream inputStream, long size) {
        Path dir = resolveCategory(category);
        Path target = resolveTarget(dir, filename);
        try {
            Files.createDirectories(dir);
            // 拒绝符号链接，避免通过预先放置的链接把写入引到存储根之外
            if (Files.isSymbolicLink(dir) || Files.isSymbolicLink(target)) {
                throw invalidPath(category, filename);
            }
            try (InputStream in = inputStream) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            String relative = baseDir.relativize(target).toString().replace('\\', '/');
            return PUBLIC_PREFIX + relative;
        } catch (IOException e) {
            log.error("保存文件失败: category={}, filename={}", category, filename, e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "文件保存失败");
        }
    }

    @Override
    public void delete(String publicPath) {
        // 外部头像 URL（如 GitHub）不是本地文件，直接忽略
        if (publicPath == null || !publicPath.startsWith(PUBLIC_PREFIX)) {
            return;
        }
        String relative = publicPath.substring(PUBLIC_PREFIX.length());
        Path target;
        try {
            target = resolveDeleteTarget(relative);
        } catch (IllegalArgumentException e) {
            log.warn("拒绝删除非法存储路径: path={}", publicPath);
            return;
        }
        // 只删除普通文件；符号链接、目录与不存在的路径均按幂等成功处理
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            log.warn("删除文件失败: path={}, err={}", publicPath, e.getClass().getSimpleName());
        }
    }

    private Path resolveCategory(String category) {
        if (category == null || category.isBlank()
                || category.indexOf('\\') >= 0 || category.indexOf('\0') >= 0) {
            throw invalidPath(category, null);
        }
        Path relative = Paths.get(category);
        if (relative.isAbsolute() || hasDotSegment(relative)) {
            throw invalidPath(category, null);
        }
        Path dir = baseDir.resolve(relative).normalize();
        // 必须是存储根下的严格子目录，不能把文件直接写到根目录
        if (!dir.startsWith(baseDir) || dir.equals(baseDir)) {
            throw invalidPath(category, null);
        }
        return dir;
    }

    private Path resolveTarget(Path dir, String filename) {
        if (filename == null || filename.isBlank()
                || filename.indexOf('/') >= 0 || filename.indexOf('\\') >= 0
                || filename.indexOf('\0') >= 0) {
            throw invalidPath(dir.toString(), filename);
        }
        Path name = Paths.get(filename);
        if (name.isAbsolute() || name.getNameCount() != 1) {
            throw invalidPath(dir.toString(), filename);
        }
        Path target = dir.resolve(name).normalize();
        // 必须留在 category 目录内，拒绝 ../ 跨子目录
        if (!target.startsWith(dir) || target.equals(dir)) {
            throw invalidPath(dir.toString(), filename);
        }
        return target;
    }

    private Path resolveDeleteTarget(String relative) {
        if (relative.isBlank()
                || relative.indexOf('\\') >= 0 || relative.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("invalid upload path");
        }
        Path relativePath = Paths.get(relative);
        if (relativePath.isAbsolute() || hasDotSegment(relativePath)) {
            throw new IllegalArgumentException("invalid upload path");
        }
        Path target = baseDir.resolve(relativePath).normalize();
        if (!target.startsWith(baseDir) || target.equals(baseDir)) {
            throw new IllegalArgumentException("invalid upload path");
        }
        return target;
    }

    private static boolean hasDotSegment(Path path) {
        for (Path segment : path) {
            String value = segment.toString();
            if (".".equals(value) || "..".equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static BizException invalidPath(String category, String filename) {
        log.error("非法存储路径: category={}, filename={}", category, filename);
        return new BizException(ErrorCode.INTERNAL_ERROR, "文件保存失败");
    }
}
