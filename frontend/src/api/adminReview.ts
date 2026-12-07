import { get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  BatchOperationResponse,
  BatchReviewRequest,
  ModerationResultResponse,
  ReviewCounts,
  ReviewQueueItem,
  ReviewTargetType,
} from '@/types/admin';

const REVIEW_SEGMENT: Record<ReviewTargetType, string> = {
  POST: 'posts',
  QUESTION: 'questions',
  ANSWER: 'answers',
};

/** 待审内容数量角标 */
export function getReviewCounts() {
  return get<ReviewCounts>('/api/admin/reviews/counts');
}

/** 待审内容列表 */
export function listReviewQueue(
  targetType: ReviewTargetType,
  page = 1,
  pageSize = 10,
) {
  return get<PageResult<ReviewQueueItem>>(
    `/api/admin/reviews/${REVIEW_SEGMENT[targetType]}`,
    { page, pageSize },
  );
}

/** 单条审核通过（note 可选 <= 255 字） */
export function approveReview(
  targetType: ReviewTargetType,
  id: Id,
  note?: string,
) {
  return post<ModerationResultResponse>(
    `/api/admin/reviews/${REVIEW_SEGMENT[targetType]}/${id}/approve`,
    note?.trim() ? { note: note.trim() } : {},
  );
}

/** 单条审核驳回（note 必填 1-255 字） */
export function rejectReview(
  targetType: ReviewTargetType,
  id: Id,
  note: string,
) {
  return post<ModerationResultResponse>(
    `/api/admin/reviews/${REVIEW_SEGMENT[targetType]}/${id}/reject`,
    { note: note.trim() },
  );
}

/** 批量审核（<= 50 项） */
export function batchReview(payload: BatchReviewRequest) {
  return post<BatchOperationResponse>('/api/admin/reviews/batch', payload);
}
