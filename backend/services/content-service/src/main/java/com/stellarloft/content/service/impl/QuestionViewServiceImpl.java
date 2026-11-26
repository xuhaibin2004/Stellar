package com.stellarloft.content.service.impl;

import com.stellarloft.content.domain.service.ViewerKeys;
import com.stellarloft.content.entity.QuestionViewDaily;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.QuestionViewMapper;
import com.stellarloft.content.service.QuestionViewService;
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
 * 问题浏览去重实现。
 *
 * <p>与 {@link PostViewServiceImpl} 完全同构：默认走 {@link ViewWriteBuffer}（Redis 去重 + 聚合回刷），
 * {@code stellar.view.buffered=false} 时退回「{@code t_question_view_daily} 唯一键去重 + 首访直写」的旧路径。
 *
 * <p>旧路径刻意不使用 INSERT IGNORE：那会把唯一键以外的错误（字段超长、约束缺失等）一起吞掉，
 * 出问题时无从排查。这里让正常 insert 抛 {@link DuplicateKeyException}，只把这一种当作「已浏览」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionViewServiceImpl implements QuestionViewService {

    /** 自然日按服务器约定时区计算，与 Jackson / 数据库时区一致 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final QuestionViewMapper questionViewMapper;
    private final QuestionMapper questionMapper;
    private final ObjectProvider<ViewWriteBuffer> viewBuffer;

    @Override
    @Transactional
    public boolean recordView(Long questionId, Long viewerId, String clientIp) {
        // 复用帖子的查看者 key 规则：u:{userId} / g:{sha256(ip)}
        String viewerKey = ViewerKeys.of(viewerId, clientIp);
        LocalDate today = LocalDate.now(ZONE);

        ViewWriteBuffer buffer = viewBuffer.getIfAvailable();
        if (buffer != null) {
            boolean counted = buffer.recordQuestionView(questionId, viewerKey, today);
            if (counted) {
                log.debug("问题浏览计数（缓冲）: questionId={}, viewerKey={}", questionId, viewerKey);
            }
            return counted;
        }

        QuestionViewDaily row = new QuestionViewDaily();
        row.setQuestionId(questionId);
        row.setViewerKey(viewerKey);
        row.setViewDate(today);

        try {
            questionViewMapper.insert(row);
        } catch (DuplicateKeyException e) {
            // 当天已浏览过：不计数，也不更新热度
            return false;
        }
        questionMapper.incrementViewCountAndHotScore(questionId);
        log.debug("问题浏览计数: questionId={}, viewerKey={}", questionId, viewerKey);
        return true;
    }
}
