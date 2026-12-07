import { del, get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type { PostListItem, QuestionListItem } from '@/types/content';
import type {
  AdminPostStatusQuery,
  AdminQuestionStatusQuery,
  BatchModerationRequest,
  BatchOperationResponse,
  ModerationResultResponse,
} from '@/types/admin';

function reasonQuery(reason?: string) {
  const trimmed = reason?.trim();
  return trimmed ? { reason: trimmed } : undefined;
}

/** 后台帖子列表 */
export function listAdminPosts(
  params: {
    status?: AdminPostStatusQuery;
    keyword?: string;
    page?: number;
    pageSize?: number;
  } = {},
) {
  return get<PageResult<PostListItem>>('/api/admin/content/posts', {
    status: params.status ?? 'ALL',
    keyword: params.keyword?.trim() || undefined,
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

/** 后台问题列表 */
export function listAdminQuestions(
  params: {
    status?: AdminQuestionStatusQuery;
    keyword?: string;
    page?: number;
    pageSize?: number;
  } = {},
) {
  return get<PageResult<QuestionListItem>>('/api/admin/content/questions', {
    status: params.status ?? 'ALL',
    keyword: params.keyword?.trim() || undefined,
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

// ===== 帖子单条处置 =====

export function setAdminPostPinned(id: Id, pinned: boolean, reason?: string) {
  const path = `/api/admin/posts/${id}/pin`;
  return pinned
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function setAdminPostFeatured(
  id: Id,
  featured: boolean,
  reason?: string,
) {
  const path = `/api/admin/posts/${id}/feature`;
  return featured
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function setAdminPostHidden(id: Id, hidden: boolean, reason?: string) {
  const path = `/api/admin/posts/${id}/hide`;
  return hidden
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function setAdminPostLocked(id: Id, locked: boolean, reason?: string) {
  const path = `/api/admin/posts/${id}/lock`;
  return locked
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function deleteAdminPost(id: Id, reason?: string) {
  return del(`/api/admin/posts/${id}`, { query: reasonQuery(reason) });
}

// ===== 问题单条处置 =====

export function setAdminQuestionPinned(
  id: Id,
  pinned: boolean,
  reason?: string,
) {
  const path = `/api/admin/questions/${id}/pin`;
  return pinned
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function setAdminQuestionFeatured(
  id: Id,
  featured: boolean,
  reason?: string,
) {
  const path = `/api/admin/questions/${id}/feature`;
  return featured
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function setAdminQuestionHidden(
  id: Id,
  hidden: boolean,
  reason?: string,
) {
  const path = `/api/admin/questions/${id}/hide`;
  return hidden
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function setAdminQuestionLocked(
  id: Id,
  locked: boolean,
  reason?: string,
) {
  const path = `/api/admin/questions/${id}/lock`;
  return locked
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function deleteAdminQuestion(id: Id, reason?: string) {
  return del(`/api/admin/questions/${id}`, { query: reasonQuery(reason) });
}

// ===== 回答、评论与私信单条处置 =====

export function setAdminAnswerHidden(
  id: Id,
  hidden: boolean,
  reason?: string,
) {
  const path = `/api/admin/answers/${id}/hide`;
  return hidden
    ? post<ModerationResultResponse>(path, undefined, {
        query: reasonQuery(reason),
      })
    : del<ModerationResultResponse>(path, { query: reasonQuery(reason) });
}

export function deleteAdminAnswer(id: Id, reason?: string) {
  return del(`/api/admin/answers/${id}`, { query: reasonQuery(reason) });
}

export function deleteAdminComment(id: Id, reason?: string) {
  return del(`/api/admin/comments/${id}`, { query: reasonQuery(reason) });
}

export function deleteAdminAnswerComment(id: Id, reason?: string) {
  return del(`/api/admin/answer-comments/${id}`, {
    query: reasonQuery(reason),
  });
}

export function deleteAdminQuestionComment(id: Id, reason?: string) {
  return del(`/api/admin/question-comments/${id}`, {
    query: reasonQuery(reason),
  });
}

export function deleteAdminMessage(id: Id, reason?: string) {
  return del(`/api/admin/messages/${id}`, { query: reasonQuery(reason) });
}

/** 批量内容处置（<= 50 项） */
export function batchModerateContent(payload: BatchModerationRequest) {
  return post<BatchOperationResponse>('/api/admin/content/batch', payload);
}
