import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { RegisterPage } from './RegisterPage';
import { LoginPage } from './LoginPage';
import { useAuthStore } from '@/stores/authStore';
import { ErrorCode } from '@/types/api';

/** 登录成功响应体。 */
function loginSuccess() {
  return {
    code: 0,
    message: 'ok',
    data: {
      accessToken: 'access-token',
      refreshToken: 'refresh-token',
      tokenType: 'Bearer',
      expiresIn: 1800,
      user: {
        id: '1001',
        username: 'tester',
        nickname: '测试用户',
        avatarUrl: null,
        role: 'USER',
        techTags: [],
      },
      twoFactorRequired: false,
      challengeToken: null,
      challengeExpiresIn: 0,
      usedRecoveryCode: false,
      recoveryCodesRemaining: null,
      twoFactorEnrollRequired: false,
    },
  };
}

describe('注册流程', () => {
  it('发送验证码时把字符串 "60"（resendAfterSeconds）正确转为数字倒计时', async () => {
    const user = userEvent.setup();

    server.use(
      http.post('*/api/auth/register/email-code', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            sent: true,
            // 后端 long 经全局 Long→string 序列化，JSON 是字符串
            expiresInSeconds: '600',
            resendAfterSeconds: '60',
          },
        }),
      ),
    );

    renderWithProviders(<RegisterPage />);

    await user.type(screen.getByLabelText('邮箱'), 'tester@example.com');
    await user.click(screen.getByRole('button', { name: /发送验证码/ }));

    // 倒计时必须基于 Number(resendAfterSeconds) 运算，而不是字符串拼接
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /后重发/ })).toBeInTheDocument();
    });

    const button = screen.getByRole('button', { name: /后重发/ });
    // 60 秒倒计时（允许 1 秒误差），若按字符串处理会得到 "60s" 之外的异常值
    const match = button.textContent?.match(/(\d+)s 后重发/);
    expect(match).not.toBeNull();
    const seconds = Number(match![1]);
    expect(seconds).toBeGreaterThan(55);
    expect(seconds).toBeLessThanOrEqual(60);
  });

  it('错误码 20012 定向标红到验证码输入框', async () => {
    const user = userEvent.setup();

    server.use(
      http.post('*/api/auth/register', () =>
        HttpResponse.json(
          {
            code: ErrorCode.REGISTER_CODE_INVALID,
            message: '验证码不正确或已过期',
            data: null,
          },
          { status: 400 },
        ),
      ),
    );

    renderWithProviders(<RegisterPage />);

    await user.type(screen.getByLabelText('用户名'), 'tester');
    await user.type(screen.getByLabelText('邮箱'), 'tester@example.com');
    await user.type(screen.getByLabelText('邮箱验证码'), '123456');
    await user.type(screen.getByLabelText('密码'), 'pass1234');
    await user.click(screen.getByRole('button', { name: '注册' }));

    await waitFor(() => {
      expect(screen.getByText('验证码不正确或已过期')).toBeInTheDocument();
    });
  });

  it('前端校验规则与后端一致：密码必须同时含字母与数字', async () => {
    const user = userEvent.setup();
    renderWithProviders(<RegisterPage />);

    await user.type(screen.getByLabelText('用户名'), 'ab');
    await user.type(screen.getByLabelText('邮箱'), 'bad-email');
    await user.type(screen.getByLabelText('邮箱验证码'), '12');
    await user.type(screen.getByLabelText('密码'), 'onlyletters');
    await user.click(screen.getByRole('button', { name: '注册' }));

    await waitFor(() => {
      expect(
        screen.getByText('用户名为 3-20 位字母、数字或下划线'),
      ).toBeInTheDocument();
    });
    expect(screen.getByText('请输入有效的邮箱地址')).toBeInTheDocument();
    expect(screen.getByText('请输入 6 位数字验证码')).toBeInTheDocument();
    expect(
      screen.getByText('密码必须同时包含字母与数字'),
    ).toBeInTheDocument();
  });
});

describe('登录三态状态机', () => {
  it('态 A：正常登录写入 authStore', async () => {
    const user = userEvent.setup();
    server.use(
      http.post('*/api/auth/login', () => HttpResponse.json(loginSuccess())),
    );

    renderWithProviders(<LoginPage />);

    await user.type(screen.getByLabelText('账号'), 'tester');
    await user.type(screen.getByLabelText('密码'), 'pass1234');
    await user.click(screen.getByRole('button', { name: '登录' }));

    await waitFor(() => {
      expect(useAuthStore.getState().accessToken).toBe('access-token');
    });
    expect(useAuthStore.getState().refreshToken).toBe('refresh-token');
    expect(useAuthStore.getState().user?.username).toBe('tester');
  });

  it('态 B：twoFactorRequired=true 时切入 TOTP / 恢复码验证态', async () => {
    const user = userEvent.setup();

    server.use(
      http.post('*/api/auth/login', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            accessToken: null,
            refreshToken: null,
            tokenType: null,
            expiresIn: 0,
            user: null,
            twoFactorRequired: true,
            challengeToken: 'challenge-abc',
            challengeExpiresIn: 300,
            usedRecoveryCode: false,
            recoveryCodesRemaining: null,
            twoFactorEnrollRequired: false,
          },
        }),
      ),
    );

    renderWithProviders(<LoginPage />);

    await user.type(screen.getByLabelText('账号'), 'tester');
    await user.type(screen.getByLabelText('密码'), 'pass1234');
    await user.click(screen.getByRole('button', { name: '登录' }));

    // 进入 2FA 验证界面
    await waitFor(() => {
      expect(screen.getByText('两步验证')).toBeInTheDocument();
    });
    expect(screen.getByText(/恢复码/)).toBeInTheDocument();

    // 未签发任何 token
    expect(useAuthStore.getState().accessToken).toBeNull();

    // 输入框不限制只能填 6 位数字（恢复码为 XXXX-XXXX-XXXX-XXXX）
    const input = screen.getByPlaceholderText('6 位动态码或恢复码');
    await user.type(input, 'ABCD-EFGH-IJKL-MNOP');
    expect(input).toHaveValue('ABCD-EFGH-IJKL-MNOP');
  });

  it('态 B：使用恢复码登录后提示剩余恢复码数量', async () => {
    const user = userEvent.setup();

    server.use(
      http.post('*/api/auth/login', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            accessToken: null,
            refreshToken: null,
            tokenType: null,
            expiresIn: 0,
            user: null,
            twoFactorRequired: true,
            challengeToken: 'challenge-abc',
            challengeExpiresIn: 300,
            usedRecoveryCode: false,
            recoveryCodesRemaining: null,
            twoFactorEnrollRequired: false,
          },
        }),
      ),
      http.post('*/api/auth/2fa/verify', () =>
        HttpResponse.json({
          ...loginSuccess(),
          data: {
            ...loginSuccess().data,
            usedRecoveryCode: true,
            recoveryCodesRemaining: 7,
          },
        }),
      ),
    );

    renderWithProviders(<LoginPage />);

    await user.type(screen.getByLabelText('账号'), 'tester');
    await user.type(screen.getByLabelText('密码'), 'pass1234');
    await user.click(screen.getByRole('button', { name: '登录' }));

    await waitFor(() => {
      expect(screen.getByText('两步验证')).toBeInTheDocument();
    });

    await user.type(
      screen.getByPlaceholderText('6 位动态码或恢复码'),
      'ABCD-EFGH-IJKL-MNOP',
    );
    await user.click(screen.getByRole('button', { name: '验证并登录' }));

    // 醒目提示剩余恢复码
    await waitFor(() => {
      expect(screen.getByText('已使用恢复码登录')).toBeInTheDocument();
    });
    expect(screen.getByText('7')).toBeInTheDocument();
  });

  it('态 C：twoFactorEnrollRequired=true 完整走通 setup → enable → 10 个恢复码弹窗', async () => {
    const user = userEvent.setup();

    const recoveryCodes = Array.from({ length: 10 }, (_, i) =>
      `CODE${String(i).padStart(4, '0')}-AAAA`,
    );

    server.use(
      http.post('*/api/auth/login', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            accessToken: null,
            refreshToken: null,
            tokenType: null,
            expiresIn: 0,
            user: null,
            twoFactorRequired: true,
            challengeToken: 'enroll-challenge',
            challengeExpiresIn: 300,
            usedRecoveryCode: false,
            recoveryCodesRemaining: null,
            twoFactorEnrollRequired: true,
          },
        }),
      ),
      http.post('*/api/auth/2fa/enroll/setup', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            secret: 'JBSWY3DPEHPK3PXP',
            otpauthUri:
              'otpauth://totp/NewStellar:tester?secret=JBSWY3DPEHPK3PXP&issuer=NewStellar',
            issuer: 'New Stellar',
            account: 'tester',
            digits: 6,
            period: 30,
            algorithm: 'SHA1',
          },
        }),
      ),
      http.post('*/api/auth/2fa/enroll/enable', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            accessToken: 'enroll-access',
            refreshToken: 'enroll-refresh',
            tokenType: 'Bearer',
            expiresIn: 1800,
            user: {
              id: '1001',
              username: 'tester',
              nickname: '测试用户',
              avatarUrl: null,
              role: 'USER',
              techTags: [],
            },
            twoFactorRequired: false,
            twoFactorEnrollRequired: false,
            challengeToken: null,
            challengeExpiresIn: 0,
            usedRecoveryCode: false,
            recoveryCodesRemaining: 10,
            recoveryCodes,
          },
        }),
      ),
    );

    renderWithProviders(<LoginPage />);

    await user.type(screen.getByLabelText('账号'), 'tester');
    await user.type(screen.getByLabelText('密码'), 'pass1234');
    await user.click(screen.getByRole('button', { name: '登录' }));

    // 1. 进入强制注册界面并拿到 setup 数据（展示二维码 + secret）
    await waitFor(() => {
      expect(screen.getByText('设置两步验证')).toBeInTheDocument();
    });
    await waitFor(() => {
      expect(screen.getByText('JBSWY3DPEHPK3PXP')).toBeInTheDocument();
    });
    // 二维码已渲染
    expect(document.querySelector('svg')).not.toBeNull();

    // 2. 输入 6 位码提交 enable
    await user.type(screen.getByLabelText(/6 位动态码/), '123456');
    await user.click(screen.getByRole('button', { name: '验证并启用' }));

    // 3. 弹出 10 个一次性恢复码
    await waitFor(() => {
      expect(screen.getByText('请立即保存恢复码')).toBeInTheDocument();
    });
    for (const code of recoveryCodes) {
      expect(screen.getByText(code)).toBeInTheDocument();
    }

    // 登录态已写入
    expect(useAuthStore.getState().accessToken).toBe('enroll-access');

    // 4. 未勾选确认时按钮禁用（不可误触关闭）
    const doneButton = screen.getByRole('button', { name: '完成并进入首页' });
    expect(doneButton).toBeDisabled();

    await user.click(screen.getByRole('checkbox'));
    expect(doneButton).toBeEnabled();
  });
});
