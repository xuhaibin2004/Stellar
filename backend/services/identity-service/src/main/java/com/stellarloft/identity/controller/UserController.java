package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.storage.FileStorage;
import com.stellarloft.common.util.ImageTypes;
import com.stellarloft.security.AuthPrincipal;
import com.stellarloft.identity.vo.AvatarResponse;
import com.stellarloft.identity.dto.UpdateMeRequest;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.vo.UserDetailResponse;
import com.stellarloft.identity.vo.UserProfileResponse;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.service.UserUploadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

/**
 * 用户接口：本人资料 / 修改资料 / 上传头像 / 公开主页。
 * Controller 只做参数接收/校验与组装，业务逻辑在 UserService。
 */
@Slf4j
@Tag(name = "用户", description = "个人资料 / 公开主页 / 头像")
@Validated
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    /** 头像大小上限：2MB */
    private static final long MAX_AVATAR_SIZE = 2 * 1024 * 1024L;

    private final UserService userService;
    private final FileStorage fileStorage;
    private final UserUploadService userUploadService;

    @Operation(summary = "当前用户完整资料", description = "需登录；在公开字段基础上增加 email / phone / status")
    @GetMapping("/me")
    public ApiResponse<UserDetailResponse> me(@AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(userService.getMyDetail(currentUser.userId()));
    }

    @Operation(summary = "修改昵称/简介/技术栈标签", description = "需登录；标签全量覆盖（先删后插，同一事务）")
    @PutMapping("/me")
    public ApiResponse<UserDetailResponse> updateMe(@Valid @RequestBody UpdateMeRequest request,
                                                    @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(userService.updateMyProfile(currentUser.userId(), request));
    }

    @Operation(summary = "上传头像", description = "需登录；multipart 字段名 file；≤2MB；仅 JPG/PNG/WebP（按文件头魔数校验）")
    @PostMapping(value = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<AvatarResponse> uploadAvatar(@RequestParam("file") MultipartFile file,
                                                    @AuthenticationPrincipal AuthPrincipal currentUser) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.INVALID_UPLOAD, "请选择要上传的图片");
        }
        if (file.getSize() > MAX_AVATAR_SIZE) {
            throw new BizException(ErrorCode.INVALID_UPLOAD, "图片不能超过 2MB");
        }
        // 只认文件头魔数，不看扩展名
        String imageType = ImageTypes.detect(file.getInputStream());
        String extension = imageType == null ? null : ImageTypes.extensionOf(imageType);
        if (extension == null) {
            throw new BizException(ErrorCode.INVALID_UPLOAD, "仅支持 JPG / PNG / WebP 图片");
        }
        String filename = UUID.randomUUID() + "." + extension;
        String oldAvatar = userService.findById(currentUser.userId())
                .map(User::getAvatarUrl)
                .orElse(null);
        String avatarUrl = fileStorage.save("avatars", filename, file.getInputStream(), file.getSize());
        try {
            userUploadService.register(currentUser.userId(), avatarUrl);
            userService.updateAvatarUrl(currentUser.userId(), avatarUrl);
        } catch (RuntimeException e) {
            fileStorage.delete(avatarUrl);
            userUploadService.delete(currentUser.userId(), avatarUrl);
            throw e;
        }
        if (oldAvatar != null && !oldAvatar.equals(avatarUrl)) {
            fileStorage.delete(oldAvatar);
            userUploadService.delete(currentUser.userId(), oldAvatar);
        }
        log.info("用户上传头像: userId={}, file={}", currentUser.userId(), avatarUrl);
        return ApiResponse.ok(new AvatarResponse(avatarUrl));
    }

    @Operation(summary = "按用户名查公开摘要", description = "游客可访问；@ 链接跳转用；不返回敏感字段")
    @GetMapping("/by-username/{username}")
    public ApiResponse<UserBrief> byUsername(@PathVariable("username") String username,
                                             @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(userService.findPublicBriefByUsername(username,
                currentUser == null ? null : currentUser.userId()));
    }

    @Operation(summary = "公开个人主页", description = "游客可访问；不返回 email / phone / status 等敏感字段；带 token 时返回 followed")
    @GetMapping("/{id}")
    public ApiResponse<UserProfileResponse> publicProfile(@PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
                                                          @AuthenticationPrincipal AuthPrincipal currentUser) {
        // 游客（permitAll）principal 为 null → followed 恒 false
        return ApiResponse.ok(userService.getPublicProfile(id,
                currentUser == null ? null : currentUser.userId()));
    }
}
