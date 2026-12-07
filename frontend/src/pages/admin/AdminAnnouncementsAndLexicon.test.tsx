import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import { AdminAnnouncementsPage } from './AdminAnnouncementsPage';
import { AdminSensitiveWordsPage } from './AdminSensitiveWordsPage';

function loginAdmin() {
  useAuthStore.getState().setSession({
    accessToken: 'admin-token',
    refreshToken: 'admin-refresh',
    user: {
      id: '1',
      username: 'admin',
      nickname: '系统管理员',
      avatarUrl: null,
      role: 'ADMIN',
      techTags: [],
    },
  });
}

describe('Phase 4B Batch 3–4：公告管理与动态敏感词词库', () => {
  it('/admin/announcements 正确转换 forcePopup 并解析长整型已读统计', async () => {
    loginAdmin();
    const user = userEvent.setup();
    let updatedPayload: Record<string, unknown> | null = null;

    const announcements = [
      {
        id: '301',
        title: '系统升级维护通知',
        summary: '周六凌晨升级维护',
        level: 'IMPORTANT',
        status: 'PUBLISHED',
        isPinned: true,
        publishedAt: '2026-12-06T10:00:00+08:00',
        scheduledPublishAt: null,
        forcePopup: 1,
        popupExpiresAt: null,
        createdAt: '2026-12-06T09:00:00+08:00',
        updatedAt: '2026-12-06T10:00:00+08:00',
        contentMarkdown: '周六 02:00 进行例行升级，预计 30 分钟。',
        createdBy: { id: '1', nickname: '系统管理员' },
      },
    ];

    server.use(
      http.get('*/api/admin/announcements', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { list: announcements, total: 1, page: 1, pageSize: 10 },
        }),
      ),
      http.put('*/api/admin/announcements/:id', async ({ request }) => {
        updatedPayload = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            ...announcements[0],
            level: updatedPayload.level,
            forcePopup: updatedPayload.forcePopup ? 1 : 0,
          },
        });
      }),
      http.get('*/api/admin/announcements/:id/stats', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            announcementId: '301',
            readCount: '128',
            acknowledgedCount: '45',
          },
        }),
      ),
    );

    renderWithProviders(<AdminAnnouncementsPage />);
    expect(await screen.findByText('系统升级维护通知')).toBeInTheDocument();

    // 打开编辑：forcePopup=1 自动勾选；切换为 NORMAL 后自动禁用并取消勾选
    await user.click(screen.getByRole('button', { name: '编辑' }));
    const editDialog = screen.getByRole('dialog', { name: '编辑公告' });
    const forceCheckbox = within(editDialog).getByLabelText(
      /开启全站强制弹窗推送/,
    ) as HTMLInputElement;
    expect(forceCheckbox).toBeChecked();
    expect(forceCheckbox).toBeEnabled();

    await user.selectOptions(
      within(editDialog).getByLabelText('公告级别'),
      'NORMAL',
    );
    expect(forceCheckbox).not.toBeChecked();
    expect(forceCheckbox).toBeDisabled();

    await user.click(
      within(editDialog).getByRole('button', { name: '保存公告' }),
    );
    await waitFor(() => {
      expect(updatedPayload).toMatchObject({
        title: '系统升级维护通知',
        level: 'NORMAL',
        pinned: true,
        forcePopup: false,
      });
    });

    // 已读统计格式化字符串型 Long 计数
    await user.click(screen.getByRole('button', { name: '已读统计' }));
    const statsDialog = screen.getByRole('dialog', { name: '公告已读统计' });
    await waitFor(() => {
      expect(within(statsDialog).getByText('128')).toBeInTheDocument();
      expect(within(statsDialog).getByText('45')).toBeInTheDocument();
    });
  });

  it('/admin/sensitive-words 展示版本未同步告警、批量导入汇总与试测分类', async () => {
    loginAdmin();
    const user = userEvent.setup();
    let batchImportPayload: Record<string, unknown> | null = null;
    let dryRunPayload: Record<string, unknown> | null = null;

    server.use(
      http.get('*/api/admin/sensitive-words/status', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            dbVersion: 5,
            localMatcherVersion: 3,
            activeCount: 18,
            inactiveCount: 2,
            staticBaselineCount: 4,
            effectiveCount: 22,
            redisSyncEnabled: true,
            lastUpdatedAt: '2026-12-07T11:30:00+08:00',
          },
        }),
      ),
      http.get('*/api/admin/sensitive-words', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            list: [
              {
                id: '501',
                word: 'BadWord',
                normalizedWord: 'badword',
                category: 'ABUSE',
                matchMode: 'WHOLE_WORD',
                active: true,
                source: 'MANUAL',
                remark: '测试记录',
                createdBy: '1',
                updatedBy: '1',
                createdAt: '2026-12-07T10:00:00+08:00',
                updatedAt: '2026-12-07T10:00:00+08:00',
              },
            ],
            total: 1,
            page: 1,
            pageSize: 10,
          },
        }),
      ),
      http.post('*/api/admin/sensitive-words/batch-import', async ({ request }) => {
        batchImportPayload = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            submitted: 3,
            imported: 2,
            skipped: 1,
            version: 6,
          },
        });
      }),
      http.post('*/api/admin/sensitive-words/test', async ({ request }) => {
        dryRunPayload = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            hit: true,
            matcherWordCount: 24,
            dynamicVersion: 6,
            matchedCategories: ['ADVERTISEMENT'],
          },
        });
      }),
    );

    renderWithProviders(<AdminSensitiveWordsPage />);
    expect(
      await screen.findByText(/版本未收敛（等待广播或 30s 对账）/),
    ).toBeInTheDocument();
    expect(screen.getByText(/DB 版本：v5 \/ 本机内核：v3/)).toBeInTheDocument();

    // 批量导入按行拆分并回显导入汇总
    await user.click(screen.getByRole('button', { name: '批量导入' }));
    const importDialog = screen.getByRole('dialog', { name: '批量导入敏感词' });
    await user.type(
      within(importDialog).getByLabelText('词条列表'),
      'spam-one\n\nspam-two\nbadword',
    );
    await user.selectOptions(
      within(importDialog).getByLabelText('统一分类'),
      'ADVERTISEMENT',
    );
    await user.click(
      within(importDialog).getByRole('button', { name: '开始导入' }),
    );

    await waitFor(() => {
      expect(batchImportPayload).toMatchObject({
        words: ['spam-one', 'spam-two', 'badword'],
        category: 'ADVERTISEMENT',
        skipDuplicates: true,
      });
      expect(screen.getByText(/提交 3 条/)).toBeInTheDocument();
      expect(screen.getByText(/v6/)).toBeInTheDocument();
    });
    await user.click(within(importDialog).getByRole('button', { name: '关闭' }));

    // 词库试测验证 hit 与 matchedCategories
    await user.click(screen.getByRole('button', { name: '词库试测' }));
    const dryRunDialog = screen.getByRole('dialog', {
      name: '敏感词词库试测',
    });
    await user.type(
      within(dryRunDialog).getByLabelText(/待测文本/),
      '欢迎扫码加微信号 spam-one',
    );
    await user.click(
      within(dryRunDialog).getByRole('button', { name: '立即试测' }),
    );

    await waitFor(() => {
      expect(dryRunPayload).toEqual({
        text: '欢迎扫码加微信号 spam-one',
      });
      expect(
        within(dryRunDialog).getByText('命中违规规则（将被拦截）'),
      ).toBeInTheDocument();
      expect(
        within(dryRunDialog).getByText('推广广告'),
      ).toBeInTheDocument();
    });
  });
});
