import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { AlertCircle, Loader2, ShieldCheck } from 'lucide-react';
import { githubCallback, verifyTwoFactor } from '@/api/auth';
import { bindGitHubOAuth } from '@/api/account';
import { useAuthStore } from '@/stores/authStore';
import { type ApiError, ErrorCode } from '@/types/api';
import { toast } from 'sonner';

export const OAUTH_INTENT_STORAGE_KEY = 'stellar_oauth_intent';

type Stage =
  | { kind: 'exchanging'; mode: 'login' | 'bind' }
  | { kind: 'twoFactor'; challengeToken: string }
  | {
      kind: 'error';
      mode: 'login' | 'bind';
      message: string;
      isEmailConflict: boolean;
    };

/**
 * GitHub OAuth 回调页：/oauth/github/callback?code=...&state=...
 *
 * 兼容两种流程：
 * - 登录（默认）：POST /api/auth/oauth/github/callback
 * - 绑定（sessionStorage['stellar_oauth_intent'] === 'bind' 且已登录）：POST /api/account/oauth/github/bind
 *
 * 关键：用 useRef 守卫防止 React 19 StrictMode 开发模式下双重调用，
 * 因为 code / state 都是一次性消费的，重复提交会被后端判定为重放而失败。
 */
export function OAuthCallbackPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const setSession = useAuthStore((state) => state.setSession);

  const initialIntent =
    typeof window !== 'undefined'
      ? window.sessionStorage.getItem(OAUTH_INTENT_STORAGE_KEY)
      : null;
  const initialMode: 'login' | 'bind' =
    initialIntent === 'bind' ? 'bind' : 'login';

  const [stage, setStage] = useState<Stage>({
    kind: 'exchanging',
    mode: initialMode,
  });
  const [code, setCode] = useState('');

  // StrictMode 守卫：同一组 code/state 只交换一次
  const exchangedRef = useRef(false);

  const codeParam = searchParams.get('code');
  const stateParam = searchParams.get('state');

  useEffect(() => {
    if (exchangedRef.current) return;

    const intent = window.sessionStorage.getItem(OAUTH_INTENT_STORAGE_KEY);
    window.sessionStorage.removeItem(OAUTH_INTENT_STORAGE_KEY);
    const isBindMode = intent === 'bind';
    const mode: 'login' | 'bind' = isBindMode ? 'bind' : 'login';

    if (!codeParam || !stateParam) {
      exchangedRef.current = true;
      setStage({
        kind: 'error',
        mode,
        message: isBindMode
          ? '缺少授权参数（code 或 state），请重新发起 GitHub 绑定。'
          : '缺少授权参数（code 或 state），请重新发起 GitHub 登录。',
        isEmailConflict: false,
      });
      return;
    }

    exchangedRef.current = true;

    if (isBindMode) {
      const accessToken = useAuthStore.getState().accessToken;
      if (!accessToken) {
        setStage({
          kind: 'error',
          mode: 'login',
          message: '当前登录态已失效，请先登录后再绑定 GitHub 账号。',
          isEmailConflict: false,
        });
        return;
      }

      bindGitHubOAuth(codeParam, stateParam)
        .then(() => {
          void queryClient.invalidateQueries({ queryKey: ['account-security'] });
          void queryClient.invalidateQueries({ queryKey: ['oauth-bindings'] });
          toast.success('GitHub 账号绑定成功');
          navigate('/settings/account', { replace: true });
        })
        .catch((error: ApiError) => {
          if (error.code === ErrorCode.OAUTH_ALREADY_BOUND) {
            setStage({
              kind: 'error',
              mode: 'bind',
              message:
                '该 GitHub 账号已绑定其他用户。请更换其他 GitHub 账号，或先在原账号中解绑。',
              isEmailConflict: false,
            });
            return;
          }
          setStage({
            kind: 'error',
            mode: 'bind',
            message: error.message || 'GitHub 绑定失败，请重试',
            isEmailConflict: false,
          });
        });
      return;
    }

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
            mode: 'login',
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
            mode: 'login',
            message:
              '该 GitHub 邮箱已注册本地账号。请先用原账号登录，再前往账号设置绑定 GitHub。',
            isEmailConflict: true,
          });
          return;
        }
        setStage({
          kind: 'error',
          mode: 'login',
          message: error.message || 'GitHub 授权失败，请重新登录',
          isEmailConflict: false,
        });
      });
  }, [codeParam, stateParam, navigate, queryClient, setSession]);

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
          {stage.mode === 'bind' ? '正在绑定 GitHub 账号…' : '正在完成 GitHub 登录…'}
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
            onClick={() => void handleVerify()}
            disabled={code.trim().length === 0}
            className="mt-4 w-full rounded-lg bg-brand-600 px-4 py-2.5 text-sm font-medium text-white hover:bg-brand-700 disabled:opacity-50"
          >
            验证并登录
          </button>
        </div>
      </div>
    );
  }

  const returnTarget = stage.mode === 'bind' ? '/settings/account' : '/login';
  const returnLabel =
    stage.mode === 'bind'
      ? '返回账号安全设置'
      : stage.isEmailConflict
        ? '用原账号登录'
        : '返回登录';

  return (
    <div className="mx-auto max-w-md px-4 py-16">
      <div className="rounded-xl border border-rose-200 bg-rose-50 p-6 text-center dark:border-rose-900/50 dark:bg-rose-950/30">
        <AlertCircle className="mx-auto h-8 w-8 text-rose-600 dark:text-rose-400" />
        <h1 className="mt-3 text-base font-semibold text-slate-900 dark:text-slate-100">
          {stage.mode === 'bind' ? 'GitHub 绑定失败' : 'GitHub 登录失败'}
        </h1>
        <p className="mt-2 text-sm text-slate-600 dark:text-slate-300">
          {stage.message}
        </p>
        <Link
          to={returnTarget}
          className="mt-5 inline-block rounded-lg bg-brand-600 px-4 py-2 text-sm font-medium text-white hover:bg-brand-700"
        >
          {returnLabel}
        </Link>
      </div>
    </div>
  );
}
