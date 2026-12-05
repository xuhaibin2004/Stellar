import type { Id } from './api';

/** 搜索类型。 */
export type SearchType = 'post' | 'question' | 'answer' | 'user' | 'tag';

/** 搜索结果页 Tab：all 走概览接口，其余走分类型接口。 */
export type SearchTab = 'all' | SearchType;

/** 排序：likes 仅 post / answer 支持。 */
export type SearchSort = 'relevance' | 'latest' | 'hot' | 'likes';

/** 高亮区间：start / end 是文本的 UTF-16 偏移，end 为开区间。 */
export interface SearchHighlight {
  start: number;
  end: number;
}

/** 搜索结果里的作者摘要。 */
export interface SearchAuthorBrief {
  id: Id;
  username: string;
  nickname: string;
  avatarUrl: string | null;
  role: string;
}

/** 搜索结果里的板块摘要。 */
export interface SearchBoardBrief {
  id: Id;
  slug: string;
  name: string;
}

/** 搜索结果里的标签摘要。 */
export interface SearchTagBrief {
  id: Id;
  name: string;
}

/** 计数摘要。 */
export interface SearchStats {
  viewCount?: number | null;
  likeCount?: number | null;
  commentCount?: number | null;
  answerCount?: number | null;
  score?: number | null;
  postCount?: number | null;
  questionCount?: number | null;
  followerCount?: number | null;
}

/** 搜索结果条目：五种类型共用一个结构，未使用字段为 null（列表字段为空数组）。 */
export interface SearchItem {
  type: SearchType;
  id: Id;
  /** 回答类型为所属问题标题，用户为昵称，标签为标签名 */
  title: string;
  /** 纯文本摘要（用户 / 标签为 null） */
  snippet: string | null;
  /** 永远返回数组 */
  titleHighlights: SearchHighlight[];
  /** 永远返回数组 */
  snippetHighlights: SearchHighlight[];
  /** 已注销时为 null */
  author: SearchAuthorBrief | null;
  /** 用户 / 标签 / 回答为 null */
  board: SearchBoardBrief | null;
  /** 仅帖子 / 问题有值 */
  tags: SearchTagBrief[];
  /** 是否因标签精确命中而出现在结果里 */
  matchedByTag: boolean;
  /** 仅回答类型 */
  questionId: Id | null;
  /** 仅问题类型 */
  answerCount: number | null;
  /** 仅问题类型 */
  solved: boolean | null;
  stats: SearchStats | null;
  /** 仅用户类型 */
  bio: string | null;
  /** 帖子为发布时间，其余为创建时间 */
  createdAt: string;
}

/** 概览里的一个类型分组。 */
export interface SearchGroup {
  type: SearchType;
  total: number;
  items: SearchItem[];
}

/** 过滤条件回显：null 表示未启用该条件。 */
export interface SearchFilterEcho {
  boardId: Id | null;
  tagId: Id | null;
  authorId: Id | null;
  from: string | null;
  to: string | null;
  /** 仅 question / answer 生效 */
  solved: boolean | null;
}

/** 搜索概览（GET /api/search）。 */
export interface SearchOverview {
  query: string;
  /** 五种类型的全量命中数；值永远是 JSON 数字 */
  counts: Record<string, number>;
  /** 固定按 post / question / answer / user / tag 顺序 */
  groups: SearchGroup[];
  filters: SearchFilterEcho;
}

/** 分类型搜索结果（GET /api/search/{type}）。 */
export interface SearchPage {
  query: string;
  type: SearchType;
  counts: Record<string, number>;
  page: {
    list: SearchItem[];
    total: number;
    page: number;
    pageSize: number;
  };
  filters: SearchFilterEcho;
  sort: SearchSort;
}

/** 搜索联想项（GET /api/search/suggest）。 */
export interface SearchSuggestion {
  type: SearchType;
  id: Id;
  text: string;
  /** 副标题（标签带内容数、用户带 @username） */
  subtitle: string | null;
  /** 永远返回数组 */
  highlights: SearchHighlight[];
}

/** 搜索查询参数。 */
export interface SearchQuery {
  q: string;
  page?: number;
  pageSize?: number;
  sort?: SearchSort;
  boardId?: Id;
  tagId?: Id;
  authorId?: Id;
  from?: string;
  to?: string;
  solved?: boolean;
}
