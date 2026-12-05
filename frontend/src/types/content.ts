import type { Id } from './api';
import type { UserRole } from './auth';

/** 内容作者摘要（content-service PostAuthorResponse）。不含 email / phone / status 等敏感字段。 */
export interface AuthorBrief {
  id: Id;
  username: string;
  nickname: string;
  avatarUrl: string | null;
  role: UserRole;
}

/** 列表项内的板块摘要（PostListItemResponse.BoardBrief）。 */
export interface BoardBrief {
  id: Id;
  slug: string;
  name: string;
}

/** 列表项内的标签摘要（PostListItemResponse.TagBrief）。 */
export interface TagBrief {
  id: Id;
  name: string;
}

/** 内容状态。HIDDEN 对所有人 404，只在后台出现。 */
export type ContentStatus =
  | 'PUBLISHED'
  | 'DRAFT'
  | 'PENDING'
  | 'REJECTED'
  | 'HIDDEN';

/** 帖子列表项（不含正文，避免大字段进列表）。 */
export interface PostListItem {
  id: Id;
  title: string;
  summary: string;
  status: ContentStatus;
  board: BoardBrief;
  tags: TagBrief[];
  author: AuthorBrief;
  viewCount: number;
  likeCount: number;
  /** 评论数（含回复） */
  commentCount: number;
  favoriteCount: number;
  isPinned: boolean;
  isFeatured: boolean;
  /** 草稿为 null */
  publishedAt: string | null;
  createdAt: string;
  isLocked: boolean;
}

/** 帖子详情 = 列表项全部字段 + 正文 + 更新时间 + 最后编辑时间 + 审核信息。 */
export interface PostDetail extends Omit<PostListItem, 'status'> {
  status: ContentStatus;
  contentMarkdown: string;
  updatedAt: string;
  /** 发布后编辑才有值 */
  lastEditedAt: string | null;
  /** 仅 REJECTED 有值，作者可见 */
  reviewNote: string | null;
}

/** 问题列表项（不含正文）。 */
export interface QuestionListItem {
  id: Id;
  title: string;
  summary: string;
  board: BoardBrief;
  tags: TagBrief[];
  author: AuthorBrief;
  answerCount: number;
  viewCount: number;
  isSolved: boolean;
  acceptedAnswerId: Id | null;
  createdAt: string;
  isPinned: boolean;
  isFeatured: boolean;
  isLocked: boolean;
  status: ContentStatus;
}

/** 问题详情。 */
export interface QuestionDetail extends QuestionListItem {
  /** 评论数（含回复） */
  commentCount: number;
  contentMarkdown: string;
  updatedAt: string;
  lastEditedAt: string | null;
  reviewNote: string | null;
}

/** 投票方向：后端返回 UP / DOWN / NONE 字符串（游客恒 NONE）。 */
export type VoteState = 'UP' | 'DOWN' | 'NONE';

/** 回答视图（AnswerView）。 */
export interface AnswerView {
  id: Id;
  questionId: Id;
  contentMarkdown: string;
  author: AuthorBrief;
  isAccepted: boolean;
  createdAt: string;
  updatedAt: string;
  lastEditedAt: string | null;
  status: ContentStatus;
  /** 仅 REJECTED 有值，回答者可见 */
  reviewNote: string | null;
  upvoteCount: number;
  downvoteCount: number;
  /** 得分 = 赞同 − 反对 */
  score: number;
  myVote: VoteState;
  /** 评论数（含回复） */
  commentCount: number;
}

/** 被回复者摘要（CommentView.ReplyToUser）。 */
export interface ReplyToUser {
  id: Id;
  nickname: string;
}

/** 评论视图（CommentView）。 */
export interface CommentView {
  id: Id;
  /** 纯文本内容，必须用文本插值渲染，禁止 v-html / dangerouslySetInnerHTML */
  content: string;
  author: AuthorBrief;
  createdAt: string;
  /** 仅回复有值，用于展示「回复 @昵称」 */
  replyToUser: ReplyToUser | null;
  /** 该评论下的回复总数（仅顶级评论有意义） */
  replyCount: number;
  /** 前 3 条回复（仅顶级评论有值，其余为空数组） */
  replies: CommentView[];
  upvoteCount: number;
  downvoteCount: number;
  score: number;
  myVote: VoteState;
}

/** 评论目标类型。 */
export type CommentTargetType = 'post' | 'question' | 'answer';

/** 评论排序。 */
export type CommentSort = 'oldest' | 'newest' | 'score';

/** 帖子互动状态（InteractionStateResponse）。 */
export interface InteractionState {
  liked: boolean;
  favorited: boolean;
  likeCount: number;
  favoriteCount: number;
}

/** 点赞 / 取消点赞返回。 */
export interface LikeResult {
  liked: boolean;
  likeCount: number;
}

/** 收藏 / 取消收藏返回。 */
export interface FavoriteResult {
  favorited: boolean;
  favoriteCount: number;
}

/** 投票返回（回答与三类评论共用）。 */
export interface VoteResult {
  myVote: VoteState;
  upvoteCount: number;
  downvoteCount: number;
  score: number;
}

/** 板块（BoardResponse）。 */
export interface Board {
  id: Id;
  slug: string;
  name: string;
  description: string | null;
  sortOrder: number;
  postCount: number;
  questionCount: number;
  active: boolean;
}

/** 标签（TagResponse）。 */
export interface Tag {
  id: Id;
  name: string;
  postCount: number;
  questionCount: number;
  active: boolean;
  description: string | null;
  followerCount: number;
  /** 仅 GET /api/tags/{id} 在登录时计算；游客与列表类接口为 null */
  following: boolean | null;
}

/** 标签关注 / 取消关注返回。 */
export interface TagFollowResult {
  tagId: Id;
  following: boolean;
  followerCount: number;
}

/** 帖子保存请求体（创建与更新共用）。 */
export interface PostSaveRequest {
  title: string;
  contentMarkdown: string;
  /** 雪花 ID 字符串 */
  boardId: Id;
  /** 标签名数组（自动创建或匹配已有标签 / 别名） */
  tagNames: string[];
  /** false = 存草稿，true = 发布（可能进入 PUBLISHED 或 PENDING） */
  publish: boolean;
}

/** 问题保存请求体。 */
export interface QuestionSaveRequest {
  title: string;
  contentMarkdown: string;
  boardId: Id;
  tagNames: string[];
}

/** 回答保存请求体。 */
export interface AnswerSaveRequest {
  contentMarkdown: string;
}

/** 评论创建请求体。 */
export interface CommentCreateRequest {
  content: string;
  /** 一级评论不传或传 null；回复某条评论或楼中楼时传被回复评论的 id */
  parentId?: Id | null;
}

/** 图片上传返回。 */
export interface UploadImageResult {
  url: string;
}

/** 列表查询参数（帖子）。 */
export interface PostListQuery {
  page?: number;
  pageSize?: number;
  boardId?: Id;
  tagId?: Id;
  authorId?: Id;
  keyword?: string;
  sort?: 'latest' | 'hot';
  following?: boolean;
  followingTags?: boolean;
}

/** 列表查询参数（问题）。 */
export interface QuestionListQuery {
  page?: number;
  pageSize?: number;
  boardId?: Id;
  tagId?: Id;
  authorId?: Id;
  keyword?: string;
  sort?: 'latest' | 'hot';
  answered?: boolean;
  solved?: boolean;
  following?: boolean;
  followingTags?: boolean;
}

/** 我的帖子状态筛选。 */
export type MyPostStatus = 'ALL' | 'DRAFT' | 'PENDING' | 'REJECTED' | 'PUBLISHED';

/** 我的提问状态筛选。 */
export type MyQuestionStatus = 'ALL' | 'PUBLISHED' | 'PENDING' | 'REJECTED';

/** 推荐帖子项：带推荐理由。 */
export interface RecommendedPost extends PostListItem {
  /** 推荐理由文案，展示为标签 */
  reasonText?: string | null;
}
