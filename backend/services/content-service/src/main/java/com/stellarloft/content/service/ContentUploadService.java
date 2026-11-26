package com.stellarloft.content.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.stellarloft.content.map.UserUploadMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 帖子配图上传登记。 */
@Service
@RequiredArgsConstructor
public class ContentUploadService {

    private final UserUploadMapper userUploadMapper;

    public void register(Long userId, String path) {
        userUploadMapper.insert(IdWorker.getId(), userId, "content", path);
    }
}
