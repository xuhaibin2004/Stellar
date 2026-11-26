package com.stellarloft.content.service.impl;

import com.stellarloft.content.entity.PostViewDaily;
import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.PostViewMapper;
import com.stellarloft.content.service.PostViewService;
import com.stellarloft.content.domain.service.ViewerKeys;
import com.stellarloft.content.support.view.ViewWriteBuffer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 浏览去重实现。
 *
 * <p>默认走 {@link ViewWriteBuffer}（Redis 去重 + 计数聚合 + 定时回刷），请求路径上<b>不写库</b>；
 * {@code stellar.view.buffered=false} 时退回旧路径：靠 {@code t_post_view_daily} 的唯一键去重，
 * 首访即 INSERT + UPDATE 热点行。
 *
 * <p>旧路径刻意不使用 INSERT IGNORE：那会把唯一键以外的错误（字段超长、外键缺失等）一起吞掉，
 * 出问题时无从排查。这里让正常 insert 抛 {@link DuplicateKeyException}，只把这一种当作「已浏览」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PostViewServiceImpl implements PostViewService {

    /** 自然日按服务器约定时区计算，与 Jackson / 数据库时区一致 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final PostViewMapper postViewMapper;
    private final PostMapper postMapper;
    private final ObjectProvider<ViewWriteBuffer> viewBuffer;

    @Override
    @Transactional
    public boolean recordView(Long postId, Long viewerId, String clientIp) {
        String viewerKey = ViewerKeys.of(viewerId, clientIp);
        LocalDate today = LocalDate.now(ZONE);

        ViewWriteBuffer buffer = viewBuffer.getIfAvailable();
        if (buffer != null) {
            boolean counted = buffer.recordPostView(postId, viewerKey, today);
            if (counted) {
                log.debug("帖子浏览计数（缓冲）: postId={}, viewerKey={}", postId, viewerKey);
            }
            return counted;
        }

        PostViewDaily row = new PostViewDaily();
        row.setPostId(postId);
        row.setViewerKey(viewerKey);
        row.setViewDate(today);

        try {
            postViewMapper.insert(row);
        } catch (DuplicateKeyException e) {
            // 当天已浏览过：不计数，也不更新热度
            return false;
        }
        postMapper.incrementViewCountAndHotScore(postId);
        log.debug("帖子浏览计数: postId={}, viewerKey={}", postId, viewerKey);
        return true;
    }
}
