package com.stellarloft.notification.domain.service;

import com.stellarloft.common.util.TextSnippets;

/**
 * 会话列表的最后消息摘要（纯函数）。
 *
 * <p>口径与提示词一致：换行 / 连续空白折叠为单空格，按 code point 截断 60 字，超出加「…」；
 * 复用 {@link TextSnippets}（与举报快照同一套折叠与截断实现）。
 */
public final class MessagePreview {

    /** 预览长度上限（t_conversation.last_message_preview VARCHAR(120) 留有余量） */
    public static final int PREVIEW_LENGTH = 60;

    private MessagePreview() {
    }

    public static String of(String content) {
        return TextSnippets.of(content, PREVIEW_LENGTH);
    }
}