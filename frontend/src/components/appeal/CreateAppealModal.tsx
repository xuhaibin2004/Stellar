import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Loader2, Plus, Scale, Trash2, Upload, X } from 'lucide-react';
import { createAppeal } from '@/api/appeal';
import { uploadImage } from '@/api/upload';
import { useAuthStore } from '@/stores/authStore';
import type { Id } from '@/types/api';
import type { AppealTargetType, LoggedInAppealType } from '@/types/appeal';
import { resolveAssetUrl } from '@/utils/asset';
import {
  APPEAL_ALLOWED_TARGETS,
  APPEAL_TYPE_LABELS,
  REPORT_TARGET_LABELS,
  validateSiteRelativeEvidenceUrl,
} from '@/utils/governanceLabels';
import { toast } from 'sonner';

const APPEAL_TYPES: LoggedInAppealType[] = [
  'USER_MUTE',
  'CONTENT_REJECT',
  'CONTENT_HIDE',
  'CONTENT_DELETE',
];

const MAX_EVIDENCE = 5;

export interface CreateAppealInitialValues {
  appealType?: LoggedInAppealType;
  targetType?: AppealTargetType;
  targetId?: Id;
}

/** 已登录用户提交申诉弹窗（支持 USER_MUTE 与 3 类内容申诉）。 */
export function CreateAppealModal({
  open,
  onClose,
  initialValues,
  onCreated,
}: {
  open: boolean;
  onClose: () => void;
  initialValues?: CreateAppealInitialValues;
  onCreated?: (appealId: Id) => void;
}) {
  const queryClient = useQueryClient();
  const currentUser = useAuthStore((state) => state.user);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const [appealType, setAppealType] =
    useState<LoggedInAppealType>('CONTENT_REJECT');
  const [targetType, setTargetType] = useState<AppealTargetType>('POST');
  const [targetId, setTargetId] = useState('');
  const [reason, setReason] = useState('');
  const [evidenceUrls, setEvidenceUrls] = useState<string[]>([]);
  const [manualUrl, setManualUrl] = useState('');
  const [uploading, setUploading] = useState(false);

  useEffect(() => {
    if (!open) return;
    const nextAppealType = initialValues?.appealType ?? 'CONTENT_REJECT';
    const allowedTargets = APPEAL_ALLOWED_TARGETS[nextAppealType];
    const nextTargetType =
      initialValues?.targetType &&
      allowedTargets.includes(initialValues.targetType)
        ? initialValues.targetType
        : allowedTargets[0];
    setAppealType(nextAppealType);
    setTargetType(nextTargetType);
    setTargetId(
      nextAppealType === 'USER_MUTE'
        ? currentUser?.id ?? ''
        : initialValues?.targetId ?? '',
    );
    setReason('');
    setEvidenceUrls([]);
    setManualUrl('');
  }, [open, initialValues, currentUser?.id]);

  const handleAppealTypeChange = (next: LoggedInAppealType) => {
    setAppealType(next);
    const allowed = APPEAL_ALLOWED_TARGETS[next];
    if (!allowed.includes(targetType)) {
      setTargetType(allowed[0]);
    }
    if (next === 'USER_MUTE') {
      setTargetType('USER');
      setTargetId(currentUser?.id ?? '');
    } else if (targetType === 'USER') {
      setTargetId('');
    }
  };

  const handleUploadFile = async (file: File) => {
    if (evidenceUrls.length >= MAX_EVIDENCE) {
      toast.error(`最多上传 ${MAX_EVIDENCE} 张举证图片`);
      return;
    }
    setUploading(true);
    try {
      const res = await uploadImage(file);
      if (res.url && !evidenceUrls.includes(res.url)) {
        setEvidenceUrls((prev) => [...prev, res.url]);
      }
      toast.success('举证图片已上传');
    } catch (error) {
      toast.error(error instanceof Error ? error.message : '图片上传失败');
    } finally {
      setUploading(false);
    }
  };

  const handleAddManualUrl = () => {
    if (evidenceUrls.length >= MAX_EVIDENCE) {
      toast.error(`举证链接最多 ${MAX_EVIDENCE} 条`);
      return;
    }
    const err = validateSiteRelativeEvidenceUrl(manualUrl);
    if (err) {
      toast.error(err);
      return;
    }
    const trimmed = manualUrl.trim();
    if (evidenceUrls.includes(trimmed)) {
      toast.info('该举证路径已添加');
      return;
    }
    setEvidenceUrls((prev) => [...prev, trimmed]);
    setManualUrl('');
  };

  const mutation = useMutation({
    mutationFn: () =>
      createAppeal({
        appealType,
        targetType,
        targetId: targetId.trim(),
        reason: reason.trim(),
        evidenceUrls: evidenceUrls.length > 0 ? evidenceUrls : undefined,
      }),
    onSuccess: (created) => {
      toast.success('申诉已提交，请等待管理员审理');
      void queryClient.invalidateQueries({ queryKey: ['my-appeals'] });
      onCreated?.(created.id);
      onClose();
    },
  });

  if (!open) return null;

  const trimmedReason = reason.trim();
  const allowedTargetTypes = APPEAL_ALLOWED_TARGETS[appealType];
  const isAccountAppeal = appealType === 'USER_MUTE';

  const handleSubmit = () => {
    if (!targetId.trim()) {
      toast.error('请填写目标 ID');
      return;
    }
    if (trimmedReason.length < 10) {
      toast.error('申诉理由至少填写 10 个字');
      return;
    }
    mutation.mutate();
  };

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-labelledby="create-appeal-title"
      onClick={() => !mutation.isPending && onClose()}
    >
      <div
        className="flex max-h-[90vh] w-full max-w-xl flex-col rounded-xl border border-slate-200 bg-white shadow-xl dark:border-slate-700 dark:bg-slate-900"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-4 border-b border-slate-200 px-6 py-4 dark:border-slate-800">
          <div className="flex items-center gap-2 text-brand-600 dark:text-brand-400">
            <Scale className="h-5 w-5" />
            <h2
              id="create-appeal-title"
              className="text-base font-semibold text-slate-900 dark:text-slate-100"
            >
              发起申诉
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={mutation.isPending}
            aria-label="关闭"
            className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="min-h-0 flex-1 space-y-4 overflow-y-auto px-6 py-5">
          <div>
            <label
              htmlFor="appeal-type"
              className="block text-xs font-medium text-slate-700 dark:text-slate-200"
            >
              申诉类型
            </label>
            <select
              id="appeal-type"
              value={appealType}
              onChange={(e) =>
                handleAppealTypeChange(e.target.value as LoggedInAppealType)
              }
              className="mt-1.5 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
            >
              {APPEAL_TYPES.map((t) => (
                <option key={t} value={t}>
                  {APPEAL_TYPE_LABELS[t]}
                </option>
              ))}
            </select>
          </div>

          <div className="grid gap-3 sm:grid-cols-2">
            <div>
              <label
                htmlFor="appeal-target-type"
                className="block text-xs font-medium text-slate-700 dark:text-slate-200"
              >
                目标类型
              </label>
              <select
                id="appeal-target-type"
                value={targetType}
                disabled={isAccountAppeal}
                onChange={(e) =>
                  setTargetType(e.target.value as AppealTargetType)
                }
                className="mt-1.5 w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm outline-none focus:border-brand-500 disabled:opacity-60 dark:border-slate-600 dark:bg-slate-800"
              >
                {allowedTargetTypes.map((tt) => (
                  <option key={tt} value={tt}>
                    {REPORT_TARGET_LABELS[tt] ?? tt}
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label
                htmlFor="appeal-target-id"
                className="block text-xs font-medium text-slate-700 dark:text-slate-200"
              >
                目标 ID
              </label>
              <input
                id="appeal-target-id"
                type="text"
                value={targetId}
                readOnly={isAccountAppeal}
                onChange={(e) => setTargetId(e.target.value)}
                placeholder="请输入被处置内容 ID"
                className="mt-1.5 w-full rounded-lg border border-slate-300 px-3 py-2 font-mono text-sm outline-none focus:border-brand-500 read-only:bg-slate-50 dark:border-slate-600 dark:bg-slate-800 dark:read-only:bg-slate-800/60"
              />
            </div>
          </div>

          <div>
            <div className="flex items-center justify-between text-xs text-slate-700 dark:text-slate-200">
              <label htmlFor="appeal-reason" className="font-medium">
                申诉理由（10–1000 字）
              </label>
              <span className="text-slate-400">{reason.length} / 1000</span>
            </div>
            <textarea
              id="appeal-reason"
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              rows={4}
              maxLength={1000}
              placeholder="请详细说明申诉依据，至少 10 个字符…"
              className="mt-1.5 w-full resize-none rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
            />
          </div>

          {/* 举证图片与站内路径 */}
          <div>
            <div className="flex items-center justify-between text-xs text-slate-700 dark:text-slate-200">
              <span className="font-medium">
                举证截图（可选，最多 {MAX_EVIDENCE} 张，仅限站内路径）
              </span>
              <button
                type="button"
                disabled={uploading || evidenceUrls.length >= MAX_EVIDENCE}
                onClick={() => fileInputRef.current?.click()}
                className="inline-flex items-center gap-1 rounded-lg border border-slate-300 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
              >
                {uploading ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <Upload className="h-3.5 w-3.5" />
                )}
                {uploading ? '上传中…' : '上传图片'}
              </button>
              <input
                ref={fileInputRef}
                type="file"
                accept="image/png,image/jpeg,image/gif,image/webp"
                className="hidden"
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  e.target.value = '';
                  if (file) void handleUploadFile(file);
                }}
              />
            </div>

            <div className="mt-2 flex gap-2">
              <input
                type="text"
                value={manualUrl}
                onChange={(e) => setManualUrl(e.target.value)}
                placeholder="或输入站内路径，如 /uploads/2026/03/proof.png"
                className="flex-1 rounded-lg border border-slate-300 px-3 py-1.5 font-mono text-xs outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
              />
              <button
                type="button"
                onClick={handleAddManualUrl}
                disabled={
                  !manualUrl.trim() || evidenceUrls.length >= MAX_EVIDENCE
                }
                className="inline-flex items-center gap-1 rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
              >
                <Plus className="h-3.5 w-3.5" />
                添加
              </button>
            </div>

            {evidenceUrls.length > 0 && (
              <div className="mt-3 grid grid-cols-2 gap-2 sm:grid-cols-3">
                {evidenceUrls.map((url) => (
                  <div
                    key={url}
                    className="group relative overflow-hidden rounded-lg border border-slate-200 bg-slate-50 dark:border-slate-700 dark:bg-slate-800"
                  >
                    <img
                      src={resolveAssetUrl(url) ?? url}
                      alt="举证预览"
                      className="h-20 w-full object-cover"
                    />
                    <button
                      type="button"
                      onClick={() =>
                        setEvidenceUrls((prev) => prev.filter((u) => u !== url))
                      }
                      aria-label={`移除 ${url}`}
                      className="absolute top-1 right-1 rounded-full bg-slate-900/70 p-1 text-white hover:bg-rose-600"
                    >
                      <Trash2 className="h-3 w-3" />
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>

        <div className="flex justify-end gap-3 border-t border-slate-200 px-6 py-4 dark:border-slate-800">
          <button
            type="button"
            onClick={onClose}
            disabled={mutation.isPending}
            className="rounded-lg border border-slate-300 px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            取消
          </button>
          <button
            type="button"
            onClick={handleSubmit}
            disabled={mutation.isPending || uploading}
            className="rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
          >
            {mutation.isPending ? '提交中…' : '提交申诉'}
          </button>
        </div>
      </div>
    </div>,
    document.body,
  );
}
