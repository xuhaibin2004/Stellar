import { del, get, post, put } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  AnswerSaveRequest,
  AnswerView,
  MyQuestionStatus,
  QuestionDetail,
  QuestionListItem,
  QuestionListQuery,
  QuestionSaveRequest,
  VoteResult,
} from '@/types/content';

/** 问题列表。 */
export function listQuestions(query: QuestionListQuery = {}) {
  return get<PageResult<QuestionListItem>>('/api/questions', query);
}

/** 我的提问（需登录）。 */
export function listMyQuestions(
  status: MyQuestionStatus = 'ALL',
  page = 1,
  pageSize = 10,
) {
  return get<PageResult<QuestionListItem>>('/api/questions/mine', {
    status,
    page,
    pageSize,
  });
}

/** 问题详情。 */
export function getQuestion(id: Id) {
  return get<QuestionDetail>(`/api/questions/${id}`);
}

/** 创建问题。 */
export function createQuestion(payload: QuestionSaveRequest) {
  return post<QuestionDetail>('/api/questions', payload);
}

/** 更新问题。 */
export function updateQuestion(id: Id, payload: QuestionSaveRequest) {
  return put<QuestionDetail>(`/api/questions/${id}`, payload);
}

/** 删除问题（204）。 */
export function deleteQuestion(id: Id) {
  return del<void>(`/api/questions/${id}`);
}

/** 回答列表（default 排序中已采纳回答置顶）。 */
export function listAnswers(
  questionId: Id,
  page = 1,
  pageSize = 10,
  sort: 'default' | 'oldest' | 'newest' = 'default',
) {
  return get<PageResult<AnswerView>>(`/api/questions/${questionId}/answers`, {
    page,
    pageSize,
    sort,
  });
}

/** 提交回答。 */
export function createAnswer(questionId: Id, payload: AnswerSaveRequest) {
  return post<AnswerView>(`/api/questions/${questionId}/answers`, payload);
}

/** 编辑回答。 */
export function updateAnswer(id: Id, payload: AnswerSaveRequest) {
  return put<AnswerView>(`/api/answers/${id}`, payload);
}

/** 删除回答（204）。 */
export function deleteAnswer(id: Id) {
  return del<void>(`/api/answers/${id}`);
}

/** 采纳回答（仅提问者，且问题未锁定）。返回更新后的 AnswerView。 */
export function acceptAnswer(id: Id) {
  return post<AnswerView>(`/api/answers/${id}/accept`);
}

/** 赞同回答。 */
export function upvoteAnswer(id: Id) {
  return post<VoteResult>(`/api/answers/${id}/upvote`);
}

/** 取消赞同。 */
export function unupvoteAnswer(id: Id) {
  return del<VoteResult>(`/api/answers/${id}/upvote`);
}

/** 反对回答。 */
export function downvoteAnswer(id: Id) {
  return post<VoteResult>(`/api/answers/${id}/downvote`);
}

/** 取消反对。 */
export function undownvoteAnswer(id: Id) {
  return del<VoteResult>(`/api/answers/${id}/downvote`);
}
