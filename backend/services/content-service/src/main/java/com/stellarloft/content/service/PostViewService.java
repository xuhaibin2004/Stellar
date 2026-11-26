package com.stellarloft.content.service;

/**
 * 浏览去重服务：同一「帖子 + 查看者 + 自然日」只计一次浏览。
 *
 * <p>实现放在 content 模块（浏览数是帖子自身计数）；其他模块无需感知。
 */
public interface PostViewService {

    /**
     * 记录一次浏览。
     *
     * @param postId   帖子 ID
     * @param viewerId 查看者 ID（游客为 null）
     * @param clientIp 客户端 IP（游客去重用；已登录时忽略）
     * @return true 表示本次计入了浏览数（当天首次），false 表示当天已看过、不计数
     */
    boolean recordView(Long postId, Long viewerId, String clientIp);
}