import { get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type { AppealStatusQuery, AppealType } from '@/types/appeal';
import type {
  AdminAppealDetailResponse,
  AdminAppealItem,
  AppealCountsResponse,
  ResolveAppealRequest,
} from '@/types/admin';

/** 后台待审申诉角标计数 */
export function getAdminAppealCounts() {
  return get<AppealCountsResponse>('/api/admin/appeals/counts');
}

/** 后台申诉队列 */
export function listAdminAppeals(
  params: {
    status?: AppealStatusQuery;
    appealType?: AppealType | '';
    targetType?: string;
    applicantId?: Id;
    page?: number;
    pageSize?: number;
  } = {},
) {
  return get<PageResult<AdminAppealItem>>('/api/admin/appeals', {
    status: params.status ?? 'PENDING',
    appealType: params.appealType || undefined,
    targetType: params.targetType || undefined,
    applicantId: params.applicantId?.trim() || undefined,
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

/** 后台申诉详情（含原治理日志与目标校验标记） */
export function getAdminAppealDetail(id: Id) {
  return get<AdminAppealDetailResponse>(`/api/admin/appeals/${id}`);
}

/** 审理申诉（USER_BAN 仅 ADMIN） */
export function resolveAdminAppeal(id: Id, payload: ResolveAppealRequest) {
  return post<AdminAppealItem>(`/api/admin/appeals/${id}/resolve`, payload);
}
