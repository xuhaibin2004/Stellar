package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.stellarloft.identity.map.UserUploadMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 头像上传登记与旧文件回收。 */
@Service
@RequiredArgsConstructor
public class UserUploadService {

    private final UserUploadMapper userUploadMapper;

    public void register(Long userId, String path) {
        userUploadMapper.insert(IdWorker.getId(), userId, "identity", path);
    }

    public void delete(Long userId, String path) {
        userUploadMapper.deleteByPath(userId, "identity", path);
    }
}
