package com.stellarloft.content.support.view;

import com.stellarloft.common.redis.InMemoryLeaseLock;
import com.stellarloft.common.redis.LeaseLock;
import com.stellarloft.content.map.PostViewMapper;
import com.stellarloft.content.map.QuestionViewMapper;
import com.stellarloft.content.map.ViewReceiptMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.LocalDate;
import java.time.ZoneId;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ViewDataRetentionCleanupJobTest {
    @Test
    @SuppressWarnings("unchecked")
    void drainsAllThreeTablesInBatchesAndRetainsTheFullReportingWindow() {
        var receipts = mock(ViewReceiptMapper.class);
        var posts = mock(PostViewMapper.class);
        var questions = mock(QuestionViewMapper.class);
        ObjectProvider<LeaseLock<?>> locks = mock(ObjectProvider.class);
        // doReturn 走 Object 入参，规避 LeaseLock<?> 捕获变量与具体实现泛型的匹配限制
        doReturn(new InMemoryLeaseLock()).when(locks).getIfAvailable();
        when(receipts.deleteBefore(any(), eq(500))).thenReturn(500, 7);
        when(posts.deleteBefore(any(), eq(500))).thenReturn(500, 1);
        when(questions.deleteBefore(any(), eq(500))).thenReturn(500, 0);

        new ViewDataRetentionCleanupJob(posts, questions, receipts, locks, 14, 30).cleanup();

        var cutoff = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(90);
        verify(receipts, times(2)).deleteBefore(any(), eq(500));
        verify(posts, times(2)).deleteBefore(cutoff, 500);
        verify(questions, times(2)).deleteBefore(cutoff, 500);
    }
}
