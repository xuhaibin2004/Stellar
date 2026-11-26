package com.stellarloft.content.support.view;

import java.time.LocalDate;
import java.util.List;

/**
 * 按日浏览行缓冲：详情页只写 Redis / 内存，回刷任务再批量落库。
 *
 * <p>与 {@link ViewCounter} 的「取走」语义不同，本接口采用 peek / ack：
 * 先读取待落库行，数据库插入成功后再确认删除；插入失败时行保留到下一轮，
 * 避免统计日表因为一次数据库抖动整批丢失。重复插入由唯一键 + INSERT IGNORE 兜底。
 */
public interface ViewDailyBuffer {

    void recordPost(long postId, String viewerKey, LocalDate date);

    void recordQuestion(long questionId, String viewerKey, LocalDate date);

    List<ViewDailyRow> peekPostRows();

    List<ViewDailyRow> peekQuestionRows();

    void ackPostRows(List<ViewDailyRow> rows);

    void ackQuestionRows(List<ViewDailyRow> rows);

    void discardPost(long postId);

    void discardQuestion(long questionId);
}
