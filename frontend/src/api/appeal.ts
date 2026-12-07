import { get, post } from './client';
import type { Id, PageResult } from '@/types/api';
import type {
  AppealCreateRequest,
  AppealCreatedResponse,
  AppealDetailResponse,
  AppealItem,
  AppealStatusQuery,
  AppealType,
  BanAppealCreateRequest,
  BanAppealStatusRequest,
} from '@/types/appeal';

/** 已登录用户提交申诉（USER_MUTE / CONTENT_*） */
export function createAppeal(payload: AppealCreateRequest) {
  return post<AppealCreatedResponse>('/api/appeals', payload);
}

/** 免登录提交封禁申诉（USER_BAN） */
export function createBanAppeal(payload: BanAppealCreateRequest) {
  return post<AppealCreatedResponse>('/api/appeals/ban', payload, {
    skipAuth: true,
  });
}

/** 免登录查询封禁申诉进度（最近 5 条） */
export function getBanAppealStatus(payload: BanAppealStatusRequest) {
  return post<AppealItem[]>('/api/appeals/ban/status', payload, {
    skipAuth: true,
  });
}

/** 查询我的申诉列表 */
export function listMyAppeals(params: {
  status?: AppealStatusQuery;
  appealType?: AppealType | '';
  page?: number;
  pageSize?: number;
} = {}) {
  return get<PageResult<AppealItem>>('/api/appeals/mine', {
    status: params.status && params.status !== 'ALL' ? params.status : undefined,
    appealType: params.appealType || undefined,
    page: params.page ?? 1,
    pageSize: params.pageSize ?? 10,
  });
}

/** 查询申诉详情（含原处罚/驳回理由） */
export function getMyAppealDetail(id: Id) {
  return get<AppealDetailResponse>(`/api/appeals/${id}`);
}

/** 撤回待处理申诉（仅 PENDING） */
export function withdrawAppeal(id: Id) {
  return post<AppealItem>(`/api/appeals/${id}/withdraw`);
}
