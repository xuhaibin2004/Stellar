import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Loader2, Upload, X } from 'lucide-react';
import { SettingsNavTabs } from '@/components/common/SettingsNavTabs';
import { getMe, updateMe, uploadAvatar } from '@/api/user';
import { MAX_AVATAR_SIZE } from '@/api/upload';
import { useAuthStore } from '@/stores/authStore';
import { resolveAssetUrl } from '@/utils/asset';
import { type ApiError, ErrorCode } from '@/types/api';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

/**
 * 校验规则与后端一致：
 * - nickname 1–32 字符
 * - bio ≤255 字符
 * - techTags 最多 8 个，每个 ≤32 字符
 */
const schema = z.object({
  nickname: z
    .string()
    .min(1, '昵称不能为空')
    .max(32, '昵称最多 32 个字符'),
  bio: z.string().max(255, '简介最多 255 个字符'),
});

type FormValues = z.infer<typeof schema>;

const MAX_TECH_TAGS = 8;
const MAX_TAG_LENGTH = 32;

/** 个人资料设置：/settings/profile（需登录）。 */
export function ProfileSettingsPage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const setUser = useAuthStore((state) => state.setUser);
  const currentUser = useAuthStore((state) => state.user);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const [techTags, setTechTags] = useState<string[]>([]);
  const [tagInput, setTagInput] = useState('');
  const [uploading, setUploading] = useState(false);

  const me = useQuery({ queryKey: ['me'], queryFn: getMe });

  const form = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { nickname: '', bio: '' },
  });

  useEffect(() => {
    if (!me.data) return;
    form.reset({
      nickname: me.data.nickname ?? '',
      bio: me.data.bio ?? '',
    });
    setTechTags(me.data.techTags ?? []);
  }, [me.data, form]);

  const save = useMutation({
    mutationFn: (values: FormValues) =>
      updateMe({ nickname: values.nickname, bio: values.bio, techTags }),
    onSuccess: (updated) => {
      // 同步 authStore 用户摘要
      if (currentUser) {
        setUser({
          ...currentUser,
          nickname: updated.nickname,
          avatarUrl: updated.avatarUrl,
          techTags: updated.techTags,
        });
      }
      toast.success('资料已保存');
      void queryClient.invalidateQueries({ queryKey: ['me'] });
      void queryClient.invalidateQueries({ queryKey: ['user-profile'] });
      navigate(`/users/${updated.id}`);
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.VALIDATION_FAILED && error.fieldErrors) {
        for (const [field, message] of Object.entries(error.fieldErrors)) {
          if (field === 'nickname' || field === 'bio') {
            form.setError(field, { message });
          } else {
            toast.error(message);
          }
        }
        return;
      }
      toast.error(error.message);
    },
  });

  const handleAvatarChange = async (file: File) => {
    if (file.size > MAX_AVATAR_SIZE) {
      toast.error('头像大小不能超过 2MB');
      return;
    }
    if (!file.type.startsWith('image/')) {
      toast.error('请选择图片文件');
      return;
    }

    setUploading(true);
    try {
      const result = await uploadAvatar(file);
      // 同步 authStore.user.avatarUrl
      if (currentUser) {
        setUser({ ...currentUser, avatarUrl: result.avatarUrl });
      }
      toast.success('头像已更新');
      void queryClient.invalidateQueries({ queryKey: ['me'] });
      void queryClient.invalidateQueries({ queryKey: ['user-profile'] });
    } catch (error) {
      toast.error(error instanceof Error ? error.message : '头像上传失败');
    } finally {
      setUploading(false);
    }
  };

  const addTag = () => {
    const name = tagInput.trim();
    if (!name) return;
    if (name.length > MAX_TAG_LENGTH) {
      toast.error(`标签最多 ${MAX_TAG_LENGTH} 个字符`);
      return;
    }
    if (techTags.length >= MAX_TECH_TAGS) {
      toast.error(`最多添加 ${MAX_TECH_TAGS} 个技术标签`);
      return;
    }
    if (techTags.includes(name)) {
      toast.error('标签已存在');
      return;
    }
    setTechTags((prev) => [...prev, name]);
    setTagInput('');
  };

  const avatarUrl = resolveAssetUrl(me.data?.avatarUrl ?? currentUser?.avatarUrl);

  return (
    <div className="mx-auto max-w-2xl">
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        个人资料设置
      </h1>

      <SettingsNavTabs />

      <div className="space-y-6 rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
        {/* 头像 */}
        <div className="flex items-center gap-4">
          {avatarUrl ? (
            <img
              src={avatarUrl}
              alt="头像"
              className="h-16 w-16 rounded-full object-cover"
            />
          ) : (
            <span className="flex h-16 w-16 items-center justify-center rounded-full bg-brand-100 text-xl font-semibold text-brand-700 dark:bg-brand-950 dark:text-brand-300">
              {(me.data?.nickname ?? '?').slice(0, 1)}
            </span>
          )}

          <div>
            <button
              type="button"
              onClick={() => fileInputRef.current?.click()}
              disabled={uploading}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              {uploading ? (
                <Loader2 className="h-4 w-4 animate-spin" />
              ) : (
                <Upload className="h-4 w-4" />
              )}
              {uploading ? '上传中…' : '上传头像'}
            </button>
            <p className="mt-1 text-xs text-slate-400">支持 JPG / PNG，大小不超过 2MB</p>
          </div>

          <input
            ref={fileInputRef}
            type="file"
            accept="image/png,image/jpeg,image/gif,image/webp"
            onChange={(event) => {
              const file = event.target.files?.[0];
              if (file) void handleAvatarChange(file);
              event.target.value = '';
            }}
            className="hidden"
          />
        </div>

        <form
          onSubmit={form.handleSubmit((values) => save.mutate(values))}
          className="space-y-4"
          noValidate
        >
          {/* 用户名（只读） */}
          <div>
            <span className="block text-sm font-medium text-slate-700 dark:text-slate-200">
              用户名
            </span>
            <p className="mt-1.5 rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-sm text-slate-500 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-400">
              @{me.data?.username}
            </p>
          </div>

          {/* 昵称 */}
          <div>
            <label
              htmlFor="nickname"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              昵称
            </label>
            <input
              id="nickname"
              type="text"
              maxLength={32}
              {...form.register('nickname')}
              className={cn(
                'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
                form.formState.errors.nickname
                  ? 'border-rose-400'
                  : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
              )}
            />
            {form.formState.errors.nickname && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.nickname.message}
              </p>
            )}
          </div>

          {/* 简介 */}
          <div>
            <label
              htmlFor="bio"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              简介
            </label>
            <textarea
              id="bio"
              rows={4}
              maxLength={255}
              placeholder="介绍一下你自己…"
              {...form.register('bio')}
              className={cn(
                'mt-1.5 w-full resize-y rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-800',
                form.formState.errors.bio
                  ? 'border-rose-400'
                  : 'border-slate-300 focus:border-brand-500 dark:border-slate-600',
              )}
            />
            {form.formState.errors.bio && (
              <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
                {form.formState.errors.bio.message}
              </p>
            )}
          </div>

          {/* 技术栈标签 */}
          <div>
            <label
              htmlFor="tagInput"
              className="block text-sm font-medium text-slate-700 dark:text-slate-200"
            >
              技术栈（最多 {MAX_TECH_TAGS} 个，每个 ≤{MAX_TAG_LENGTH} 字符）
            </label>
            <div className="mt-1.5 flex gap-2">
              <input
                id="tagInput"
                type="text"
                value={tagInput}
                onChange={(event) => setTagInput(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key === 'Enter') {
                    event.preventDefault();
                    addTag();
                  }
                }}
                placeholder="如 Java、Spring Boot、React"
                className="flex-1 rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none transition focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
              />
              <button
                type="button"
                onClick={addTag}
                className="rounded-lg border border-slate-300 px-4 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
              >
                添加
              </button>
            </div>
            {techTags.length > 0 && (
              <div className="mt-2 flex flex-wrap gap-1.5">
                {techTags.map((tag) => (
                  <span
                    key={tag}
                    className="inline-flex items-center gap-1 rounded-full bg-brand-50 px-2.5 py-0.5 text-xs font-medium text-brand-700 dark:bg-brand-950/60 dark:text-brand-300"
                  >
                    {tag}
                    <button
                      type="button"
                      onClick={() =>
                        setTechTags((prev) => prev.filter((t) => t !== tag))
                      }
                      aria-label={`移除标签 ${tag}`}
                      className="text-brand-400 hover:text-rose-600"
                    >
                      <X className="h-3 w-3" />
                    </button>
                  </span>
                ))}
              </div>
            )}
          </div>

          <div className="flex justify-end gap-3 pt-2">
            <button
              type="button"
              onClick={() => navigate(-1)}
              className="rounded-lg border border-slate-300 px-4 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              取消
            </button>
            <button
              type="submit"
              disabled={save.isPending}
              className="rounded-lg bg-brand-600 px-5 py-2 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
            >
              {save.isPending ? '保存中…' : '保存资料'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
