import { get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type { ReportTargetType } from '@/types/report';
import type {
  AdminReportItem,
  AdminReportStatusQuery,
  BatchOperationResponse,
  BatchResolveReportRequest,
  ResolveReportRequest,
} from '@/types/admin';

/** 后台举报队列 */
export function listAdminReports(
  params: {
    status?: AdminReportStatusQuery;
    targetType?: ReportTargetType | '';
    page?: number;
    pageSize?: number;
  } = {},
) {
  return get<PageResult<AdminReportItem>>('/api/admin/reports', {
    status: params.status ?? 'PENDING',
    targetType: params.targetType || undefined,
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

/** 后台举报详情 */
export function getAdminReportDetail(id: Id) {
  return get<AdminReportItem>(`/api/admin/reports/${id}`);
}

/** 处理单条举报 */
export function resolveAdminReport(id: Id, payload: ResolveReportRequest) {
  return post<AdminReportItem>(`/api/admin/reports/${id}/resolve`, payload);
}

/** 批量处理举报（<= 50 项） */
export function batchResolveAdminReports(payload: BatchResolveReportRequest) {
  return post<BatchOperationResponse>(
    '/api/admin/reports/batch-resolve',
    payload,
  );
}
