package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.storage.FileStorage;
import com.stellarloft.common.util.ImageTypes;
import com.stellarloft.content.service.ContentUploadService;
import com.stellarloft.content.vo.ImageUploadResponse;
import com.stellarloft.content.support.UploadRateLimiter;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 内容图片上传接口（帖子配图）。
 * 安全要点：只认文件头魔数、UUID 文件名、按年月分目录、5MB 上限、用户级频控；
 * /uploads/** 仍为只读静态映射。
 */
@Slf4j
@Tag(name = "上传", description = "帖子内容图片")
@RestController
@RequestMapping("/api/uploads")
@RequiredArgsConstructor
public class UploadController {

    /** 内容图片大小上限：5MB（与全局 multipart 限额一致） */
    private static final long MAX_IMAGE_SIZE = 5 * 1024 * 1024L;

    private final FileStorage fileStorage;
    private final UploadRateLimiter uploadRateLimiter;
    private final ContentUploadService contentUploadService;

    @Operation(summary = "上传帖子配图",
            description = "需登录；multipart 字段名 file；≤5MB；仅 JPG/PNG/WebP/GIF（按文件头魔数校验）；每用户每分钟最多 10 张")
    @PostMapping(value = "/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<ImageUploadResponse> uploadImage(@RequestParam("file") MultipartFile file,
                                                        @AuthenticationPrincipal AuthPrincipal currentUser) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_UPLOAD, "请选择要上传的图片");
        }
        if (file.getSize() > MAX_IMAGE_SIZE) {
            throw new BizException(ErrorCode.INVALID_UPLOAD, "图片不能超过 5MB");
        }
        // 只认文件头魔数，不看扩展名
        String imageType = ImageTypes.detect(file.getInputStream());
        String extension = imageType == null ? null : ImageTypes.extensionOf(imageType);
        if (extension == null) {
            throw new BizException(ErrorCode.INVALID_UPLOAD, "仅支持 JPG / PNG / WebP / GIF 图片");
        }
        uploadRateLimiter.tryAcquire(currentUser.userId());
        // 按年月分目录：posts/yyyy/MM/uuid.ext
        LocalDate now = LocalDate.now();
        String category = "posts/" + now.getYear() + "/" + String.format("%02d", now.getMonthValue());
        String filename = UUID.randomUUID() + "." + extension;
        String url = fileStorage.save(category, filename, file.getInputStream(), file.getSize());
        try {
            contentUploadService.register(currentUser.userId(), url);
        } catch (RuntimeException e) {
            fileStorage.delete(url);
            throw e;
        }
        log.info("帖子配图上传: userId={}, url={}", currentUser.userId(), url);
        return ApiResponse.ok(new ImageUploadResponse(url));
    }
}
