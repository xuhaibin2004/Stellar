import { get, post } from './client';
import type { PageResult } from '@/types/api';
import type {
  ReportCreateRequest,
  ReportCreatedResponse,
  ReportItem,
} from '@/types/report';

/** 提交举报（HTTP 201） */
export function createReport(payload: ReportCreateRequest) {
  return post<ReportCreatedResponse>('/api/reports', payload);
}

/** 我的举报记录 */
export function listMyReports(page = 1, pageSize = 10) {
  return get<PageResult<ReportItem>>('/api/reports/mine', {
    page,
    pageSize,
  });
}
