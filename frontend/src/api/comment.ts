import { del, get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  CommentCreateRequest,
  CommentSort,
  CommentTargetType,
  CommentView,
  VoteResult,
} from '@/types/content';

/**
 * 三类评论的路径差异（后端 3 套完全对称的接口）。
 *
 * | 维度       | post                        | question                        | answer                        |
 * | 列表/新增  | /api/posts/{id}/comments    | /api/questions/{id}/comments    | /api/answers/{id}/comments    |
 * | 楼中楼     | /api/comments/{rootId}/replies | /api/question-comments/{rootId}/replies | /api/answer-comments/{rootId}/replies |
 * | 删除       | /api/comments/{id}          | /api/question-comments/{id}    | /api/answer-comments/{id}     |
 * | 投票       | /api/comments/{id}/upvote   | /api/question-comments/{id}/upvote | /api/answer-comments/{id}/upvote |
 */
const TARGET_SEGMENT: Record<CommentTargetType, string> = {
  post: 'posts',
  question: 'questions',
  answer: 'answers',
};

const COMMENT_RESOURCE: Record<CommentTargetType, string> = {
  post: 'comments',
  question: 'question-comments',
  answer: 'answer-comments',
};

/** 目标内容下的评论列表路径。 */
function targetCommentsPath(targetType: CommentTargetType, targetId: Id): string {
  return `/api/${TARGET_SEGMENT[targetType]}/${targetId}/comments`;
}

/** 单条评论资源路径（删除用）。 */
function commentPath(targetType: CommentTargetType, commentId: Id): string {
  return `/api/${COMMENT_RESOURCE[targetType]}/${commentId}`;
}

/** 楼中楼分页路径。 */
function repliesPath(targetType: CommentTargetType, rootId: Id): string {
  return `/api/${COMMENT_RESOURCE[targetType]}/${rootId}/replies`;
}

/**
 * 统一评论适配器：供 <CommentSection /> 三端复用。
 */
export interface CommentApi {
  list: (
    page: number,
    pageSize: number,
    sort: CommentSort,
  ) => Promise<PageResult<CommentView>>;
  create: (payload: CommentCreateRequest) => Promise<CommentView>;
  listReplies: (
    rootId: Id,
    page: number,
    pageSize: number,
  ) => Promise<PageResult<CommentView>>;
  remove: (commentId: Id) => Promise<void>;
  upvote: (commentId: Id) => Promise<VoteResult>;
  unupvote: (commentId: Id) => Promise<VoteResult>;
  downvote: (commentId: Id) => Promise<VoteResult>;
  undownvote: (commentId: Id) => Promise<VoteResult>;
}

/** 构造某目标类型的评论适配器。 */
export function createCommentApi(
  targetType: CommentTargetType,
  targetId: Id,
): CommentApi {
  const base = targetCommentsPath(targetType, targetId);
  const resource = (commentId: Id) => commentPath(targetType, commentId);

  return {
    list: (page, pageSize, sort) =>
      get<PageResult<CommentView>>(base, { page, pageSize, sort }),

    create: (payload) => post<CommentView>(base, payload),

    listReplies: (rootId, page, pageSize) =>
      get<PageResult<CommentView>>(repliesPath(targetType, rootId), {
        page,
        pageSize,
      }),

    remove: (commentId) => del<void>(resource(commentId)),

    upvote: (commentId) => post<VoteResult>(`${resource(commentId)}/upvote`),

    unupvote: (commentId) => del<VoteResult>(`${resource(commentId)}/upvote`),

    downvote: (commentId) => post<VoteResult>(`${resource(commentId)}/downvote`),

    undownvote: (commentId) =>
      del<VoteResult>(`${resource(commentId)}/downvote`),
  };
}
