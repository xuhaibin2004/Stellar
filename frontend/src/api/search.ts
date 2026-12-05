import { get } from './client';
import type {
  SearchOverview,
  SearchPage,
  SearchQuery,
  SearchSuggestion,
  SearchType,
} from '@/types/search';

/** 搜索概览（综合 Tab）。 */
export function searchOverview(query: SearchQuery & { limit?: number }) {
  const { q, limit = 5, ...filters } = query;
  return get<SearchOverview>('/api/search', { q, limit, ...filters });
}

/** 分类型搜索。 */
export function searchByType(type: SearchType, query: SearchQuery) {
  const { q, page = 1, pageSize = 10, sort = 'relevance', ...filters } = query;
  return get<SearchPage>(`/api/search/${type}`, {
    q,
    page,
    pageSize,
    sort,
    ...filters,
  });
}

/** 搜索联想。 */
export function searchSuggest(q: string, limit = 8) {
  return get<SearchSuggestion[]>('/api/search/suggest', { q, limit });
}
