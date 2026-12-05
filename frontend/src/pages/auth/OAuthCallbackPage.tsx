import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { AlertCircle, Loader2, ShieldCheck } from 'lucide-react';
import { githubCallback, verifyTwoFactor } from '@/api/auth';
import { useAuthStore } from '@/stores/authStore';
import { type ApiError, ErrorCode } from '@/types/api';
import { toast } from 'sonner';

type Stage =
  | { kind: 'exchanging' }
  | { kind: 'twoFactor'; challengeToken: string }
  | { kind: 'error'; message: string; isEmailConflict: boolean };

/**
 * GitHub OAuth 回调页：/oauth/github/callback?code=...&state=...
 *
 * 关键：用 useRef 守卫防止 React 19 StrictMode 开发模式下双重调用，
 * 因为 code / state 都是一次性消费的，重复提交会被后端判定为重放而失败。
 */
export function OAuthCallbackPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const setSession = useAuthStore((state) => state.setSession);
  const [stage, setStage] = useState<Stage>({ kind: 'exchanging' });
  const [code, setCode] = useState('');

  // StrictMode 守卫：同一组 code/state 只交换一次
  const exchangedRef = useRef(false);

  const codeParam = searchParams.get('code');
  const stateParam = searchParams.get('state');

  useEffect(() => {
    if (exchangedRef.current) return;

    if (!codeParam || !stateParam) {
      setStage({
        kind: 'error',
        message: '缺少授权参数（code 或 state），请重新发起 GitHub 登录。',
        isEmailConflict: false,
      });
      return;
    }

    exchangedRef.current = true;

    githubCallback(codeParam, stateParam)
      .then((res) => {
        if (res.twoFactorRequired) {
          setStage({
            kind: 'twoFactor',
            challengeToken: res.challengeToken ?? '',
          });
          return;
        }
        if (!res.accessToken || !res.refreshToken || !res.user) {
          setStage({
            kind: 'error',
            message: '登录响应不完整，请重试。',
            isEmailConflict: false,
          });
          return;
        }
        setSession({
          accessToken: res.accessToken,
          refreshToken: res.refreshToken,
          user: res.user,
        });
        toast.success('GitHub 登录成功');
        navigate('/', { replace: true });
      })
      .catch((error: ApiError) => {
        if (error.code === ErrorCode.OAUTH_EMAIL_CONFLICT) {
          setStage({
            kind: 'error',
            message:
              '该 GitHub 邮箱已注册本地账号。请先用原账号登录，再前往账号设置绑定 GitHub。',
            isEmailConflict: true,
          });
          return;
        }
        setStage({
          kind: 'error',
          message: error.message || 'GitHub 授权失败，请重新登录',
          isEmailConflict: false,
        });
      });
  }, [codeParam, stateParam, navigate, setSession]);

  const handleVerify = async () => {
    if (stage.kind !== 'twoFactor') return;
    try {
      const res = await verifyTwoFactor(stage.challengeToken, code.trim());
      if (!res.accessToken || !res.refreshToken || !res.user) {
        toast.error('登录响应不完整，请重试');
        return;
      }
      setSession({
        accessToken: res.accessToken,
        refreshToken: res.refreshToken,
        user: res.user,
      });
      toast.success('登录成功');
      navigate('/', { replace: true });
    } catch (error) {
      toast.error(error instanceof Error ? error.message : '验证码不正确');
    }
  };

  if (stage.kind === 'exchanging') {
    return (
      <div className="flex flex-col items-center justify-center py-24">
        <Loader2 className="h-8 w-8 animate-spin text-brand-600" />
        <p className="mt-4 text-sm text-slate-600 dark:text-slate-300">
          正在完成 GitHub 登录…
        </p>
      </div>
    );
  }

  if (stage.kind === 'twoFactor') {
    return (
      <div className="mx-auto max-w-md px-4 py-16">
        <div className="rounded-xl border border-slate-200 bg-white p-6 dark:border-slate-800 dark:bg-slate-900">
          <div className="flex items-center gap-2 text-brand-600 dark:text-brand-400">
            <ShieldCheck className="h-5 w-5" />
            <h1 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
              两步验证
            </h1>
          </div>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
            请输入验证器 6 位动态码或恢复码。
          </p>
          <input
            type="text"
            autoFocus
            value={code}
            onChange={(event) => setCode(event.target.value)}
            placeholder="6 位动态码或恢复码"
            className="mt-4 w-full rounded-lg border border-slate-300 px-3 py-2.5 text-center font-mono tracking-wider outline-none focus:border-brand-500 dark:border-slate-600 dark:bg-slate-800"
          />
          <button
            type="button"
            onClick={handleVerify}
            disabled={code.trim().length === 0}
            className="mt-4 w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
          >
            验证并登录
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-md px-4 py-16">
      <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
        <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
        <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
          GitHub 登录失败
        </h1>
        <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
          {stage.message}
        </p>
        <Link
          to="/login"
          className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
        >
          {stage.isEmailConflict ? '用原账号登录' : '返回登录'}
        </Link>
      </div>
    </div>
  );
}
