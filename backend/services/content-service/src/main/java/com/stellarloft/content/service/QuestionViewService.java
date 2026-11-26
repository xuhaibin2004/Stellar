package com.stellarloft.content.service;

/**
 * 问题浏览去重服务。
 *
 * <p>与帖子浏览去重同构：唯一键 (question_id, viewer_key, view_date) 冲突即「当天已看过」，
 * 只有首次浏览才让 view_count +1、hot_score +1。
 */
public interface QuestionViewService {

    /**
     * 记录一次浏览。
     *
     * @param questionId 问题 ID
     * @param viewerId   当前登录用户 ID（游客为 null）
     * @param clientIp   客户端 IP（游客去重用的 key 来源；已登录时忽略）
     * @return true 表示本次是当天首次浏览并已计数；false 表示重复浏览，未计数
     */
    boolean recordView(Long questionId, Long viewerId, String clientIp);
}