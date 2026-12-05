import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { X } from 'lucide-react';
import { createQuestion, getQuestion, updateQuestion } from '@/api/question';
import { listBoards } from '@/api/board';
import { MarkdownEditor } from '@/components/markdown/MarkdownEditor';
import { DetailSkeleton } from '@/components/common/LoadingSkeleton';
import { type ApiError, ErrorCode } from '@/types/api';
import { cn } from '@/utils/cn';
import { toast } from 'sonner';

const schema = z.object({
  title: z.string().min(1, '请输入标题').max(100, '标题最多 100 个字符'),
  boardId: z.string().min(1, '请选择板块'),
  tagInput: z.string().optional(),
});

type FormValues = z.infer<typeof schema>;

const MAX_TAGS = 5;

/** 问题编辑器：创建（/questions/new）与编辑（/questions/:id/edit）共用。 */
export function QuestionEditorPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const isEdit = Boolean(id);
  const [content, setContent] = useState('');
  const [tags, setTags] = useState<string[]>([]);
  const [contentError, setContentError] = useState<string | null>(null);

  const form = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { title: '', boardId: '', tagInput: '' },
  });

  const boards = useQuery({ queryKey: ['boards'], queryFn: listBoards });

  const existing = useQuery({
    queryKey: ['question', id],
    queryFn: () => getQuestion(id!),
    enabled: isEdit,
  });

  useEffect(() => {
    if (!existing.data) return;
    form.reset({
      title: existing.data.title,
      boardId: existing.data.board.id,
      tagInput: '',
    });
    setContent(existing.data.contentMarkdown);
    setTags(existing.data.tags.map((tag) => tag.name));
  }, [existing.data, form]);

  const save = useMutation({
    mutationFn: (values: FormValues) => {
      const payload = {
        title: values.title,
        contentMarkdown: content,
        boardId: values.boardId,
        tagNames: tags,
      };
      return isEdit ? updateQuestion(id!, payload) : createQuestion(payload);
    },
    onSuccess: (result) => {
      toast.success(isEdit ? '问题已更新' : '问题已发布');
      navigate(`/questions/${result.id}`);
    },
    onError: (error: ApiError) => {
      if (error.code === ErrorCode.VALIDATION_FAILED && error.fieldErrors) {
        let matched = false;
        for (const [field, message] of Object.entries(error.fieldErrors)) {
          if (field === 'title' || field === 'boardId') {
            form.setError(field, { message });
            matched = true;
          }
          if (field === 'contentMarkdown') {
            setContentError(message);
            matched = true;
          }
          if (field === 'tagNames') {
            toast.error(message);
            matched = true;
          }
        }
        if (matched) return;
      }
      toast.error(error.message);
    },
  });

  const handleSubmit = () => {
    setContentError(null);
    if (!content.trim()) {
      setContentError('请输入问题描述');
      return;
    }
    void form.handleSubmit((values) => save.mutate(values))();
  };

  const addTag = (raw: string) => {
    const name = raw.trim();
    if (!name) return;
    if (tags.length >= MAX_TAGS) {
      toast.error(`最多添加 ${MAX_TAGS} 个标签`);
      return;
    }
    if (tags.includes(name)) {
      toast.error('标签已存在');
      return;
    }
    setTags((prev) => [...prev, name]);
    form.setValue('tagInput', '');
  };

  if (isEdit && existing.isLoading) return <DetailSkeleton />;

  const activeBoards = (boards.data ?? []).filter((board) => board.active);

  return (
    <div className="mx-auto max-w-5xl">
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        {isEdit ? '编辑问题' : '发起提问'}
      </h1>

      <div className="space-y-4">
        <div>
          <label
            htmlFor="title"
            className="block text-sm font-medium text-slate-700 dark:text-slate-200"
          >
            标题
          </label>
          <input
            id="title"
            type="text"
            placeholder="用一句话描述你的问题"
            {...form.register('title')}
            className={cn(
              'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-900',
              form.formState.errors.title
                ? 'border-rose-400'
                : 'border-slate-300 focus:border-brand-500 dark:border-slate-700',
            )}
          />
          {form.formState.errors.title && (
            <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
              {form.formState.errors.title.message}
            </p>
          )}
        </div>

        <div>
          <label
            htmlFor="boardId"
            className="block text-sm font-medium text-slate-700 dark:text-slate-200"
          >
            板块
          </label>
          <select
            id="boardId"
            {...form.register('boardId')}
            className={cn(
              'mt-1.5 w-full rounded-lg border px-3 py-2 text-sm outline-none transition dark:bg-slate-900',
              form.formState.errors.boardId
                ? 'border-rose-400'
                : 'border-slate-300 focus:border-brand-500 dark:border-slate-700',
            )}
          >
            <option value="">请选择板块</option>
            {activeBoards.map((board) => (
              <option key={board.id} value={board.id}>
                {board.name}
              </option>
            ))}
          </select>
          {form.formState.errors.boardId && (
            <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
              {form.formState.errors.boardId.message}
            </p>
          )}
        </div>

        <div>
          <label
            htmlFor="tagInput"
            className="block text-sm font-medium text-slate-700 dark:text-slate-200"
          >
            标签（最多 {MAX_TAGS} 个）
          </label>
          <div className="mt-1.5 flex gap-2">
            <input
              id="tagInput"
              type="text"
              placeholder="输入标签名后回车添加"
              {...form.register('tagInput')}
              onKeyDown={(event) => {
                if (event.key === 'Enter') {
                  event.preventDefault();
                  addTag(form.getValues('tagInput') ?? '');
                }
              }}
              className="flex-1 rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none transition focus:border-brand-500 dark:border-slate-700 dark:bg-slate-900"
            />
            <button
              type="button"
              onClick={() => addTag(form.getValues('tagInput') ?? '')}
              className="rounded-lg border border-slate-300 px-4 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
            >
              添加
            </button>
          </div>
          {tags.length > 0 && (
            <div className="mt-2 flex flex-wrap gap-1.5">
              {tags.map((tag) => (
                <span
                  key={tag}
                  className="inline-flex items-center gap-1 rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-medium text-slate-700 dark:bg-slate-800 dark:text-slate-300"
                >
                  {tag}
                  <button
                    type="button"
                    onClick={() => setTags((prev) => prev.filter((t) => t !== tag))}
                    aria-label={`移除标签 ${tag}`}
                    className="text-slate-400 hover:text-rose-600"
                  >
                    <X className="h-3 w-3" />
                  </button>
                </span>
              ))}
            </div>
          )}
        </div>

        <div>
          <span className="block text-sm font-medium text-slate-700 dark:text-slate-200">
            问题描述
          </span>
          <MarkdownEditor value={content} onChange={setContent} className="mt-1.5" />
          {contentError && (
            <p className="mt-1 text-xs text-rose-600 dark:text-rose-400">
              {contentError}
            </p>
          )}
        </div>

        <div className="flex items-center justify-end gap-3 pt-2">
          <button
            type="button"
            onClick={() => navigate(-1)}
            className="rounded-lg border border-slate-300 px-4 py-2 text-sm text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-200 dark:hover:bg-slate-800"
          >
            取消
          </button>
          <button
            type="button"
            onClick={handleSubmit}
            disabled={save.isPending}
            className="rounded-lg bg-brand-600 px-5 py-2 text-sm font-medium text-white transition hover:bg-brand-700 disabled:opacity-50"
          >
            {save.isPending ? '提交中…' : isEdit ? '保存' : '发布问题'}
          </button>
        </div>
      </div>
    </div>
  );
}
