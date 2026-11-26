package com.stellarloft.content.support.view;

import java.time.LocalDate;

/**
 * 浏览写入缓冲：详情页每被打开一次就调用一次，必须<b>不碰数据库</b>。
 *
 * <p>返回值的语义与改造前一致（{@code true} = 本次计入了浏览数），
 * 调用方 {@code PostViewService} 据此决定要不要把返回的 viewCount +1。
 */
public interface ViewWriteBuffer {

    boolean recordPostView(long postId, String viewerKey, LocalDate date);

    boolean recordQuestionView(long questionId, String viewerKey, LocalDate date);
}
