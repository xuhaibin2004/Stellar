import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { server } from '@/test/msw/server';
import { renderWithProviders } from '@/test/utils';
import { useAuthStore } from '@/stores/authStore';
import type { Board } from '@/types/adminOps';
import { AdminBoardsPage } from './AdminBoardsPage';
import { AdminTagsPage } from './AdminTagsPage';
import { AdminBadgesPage } from './AdminBadgesPage';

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

describe('Phase 4B Batch 1–2：板块、标签治理与徽章颁撤', () => {
  it('/admin/boards 新建校验 slug 正则，且编辑模式不发送 slug', async () => {
    loginAdmin();
    const user = userEvent.setup();
    const boards: Board[] = [
      {
        id: '10',
        slug: 'backend',
        name: '后端架构',
        description: 'Java 与分布式系统',
        sortOrder: 10,
        postCount: 12,
        questionCount: 5,
        active: true,
      },
    ];
    let lastCreateBody: Record<string, unknown> | null = null;
    let lastUpdateBody: Record<string, unknown> | null = null;

    server.use(
      http.get('*/api/admin/boards', () =>
        HttpResponse.json({ code: 0, message: 'ok', data: boards }),
      ),
      http.post('*/api/admin/boards', async ({ request }) => {
        lastCreateBody = (await request.json()) as Record<string, unknown>;
        const created = {
          id: '11',
          slug: String(lastCreateBody.slug),
          name: String(lastCreateBody.name),
          description: (lastCreateBody.description as string | null) ?? null,
          sortOrder: Number(lastCreateBody.sortOrder ?? 100),
          postCount: 0,
          questionCount: 0,
          active: true,
        };
        boards.push(created);
        return HttpResponse.json(
          { code: 0, message: 'ok', data: created },
          { status: 201 },
        );
      }),
      http.put('*/api/admin/boards/:id', async ({ request }) => {
        lastUpdateBody = (await request.json()) as Record<string, unknown>;
        boards[0] = {
          ...boards[0],
          name: String(lastUpdateBody.name),
          sortOrder: Number(lastUpdateBody.sortOrder),
        };
        return HttpResponse.json({ code: 0, message: 'ok', data: boards[0] });
      }),
    );

    renderWithProviders(<AdminBoardsPage />);
    expect(await screen.findByText('后端架构')).toBeInTheDocument();

    // 1) 新建板块校验非法 slug
    await user.click(screen.getByRole('button', { name: /新建板块/ }));
    const createDialog = screen.getByRole('dialog', { name: '新建板块' });
    await user.type(
      within(createDialog).getByLabelText(/URL 标识/),
      'Invalid_Slug!',
    );
    await user.type(within(createDialog).getByLabelText(/展示名称/), '测试板块');
    await user.click(within(createDialog).getByRole('button', { name: '保存' }));
    expect(
      screen.getByText(/slug 须以小写字母或数字开头/),
    ).toBeInTheDocument();
    expect(lastCreateBody).toBeNull();

    // 修正为合法 slug 后提交成功
    const slugField = within(createDialog).getByLabelText(/URL 标识/);
    await user.clear(slugField);
    await user.type(slugField, 'cloud-native');
    await user.click(within(createDialog).getByRole('button', { name: '保存' }));
    await waitFor(() => {
      expect(lastCreateBody).toMatchObject({
        slug: 'cloud-native',
        name: '测试板块',
        sortOrder: 100,
      });
    });

    // 2) 编辑板块：slug 只读且请求体不包含 slug
    const editButtons = await screen.findAllByRole('button', { name: '编辑' });
    await user.click(editButtons[0]);
    const editDialog = screen.getByRole('dialog', { name: '编辑板块' });
    expect(within(editDialog).getByLabelText(/URL 标识/)).toBeDisabled();
    const editName = within(editDialog).getByLabelText(/展示名称/);
    await user.clear(editName);
    await user.type(editName, '后端与中间件');
    await user.click(within(editDialog).getByRole('button', { name: '保存' }));

    await waitFor(() => {
      expect(lastUpdateBody).toEqual({
        name: '后端与中间件',
        description: 'Java 与分布式系统',
        sortOrder: 10,
      });
      expect(lastUpdateBody).not.toHaveProperty('slug');
    });
  });

  it('/admin/tags 支持改名保留旧别名、合并拦截同 ID 与空标签删除限制', async () => {
    loginAdmin();
    const user = userEvent.setup();

    let updatePayload: Record<string, unknown> | null = null;
    let mergePayload: Record<string, unknown> | null = null;

    const tags = [
      {
        id: '201',
        name: 'JS',
        description: '前端脚本',
        postCount: 8,
        questionCount: 2,
        active: true,
        aliases: [],
        createdAt: '2026-12-01T10:00:00+08:00',
        updatedAt: '2026-12-02T10:00:00+08:00',
      },
      {
        id: '202',
        name: 'JavaScript',
        description: '标准名称',
        postCount: 0,
        questionCount: 0,
        active: true,
        aliases: [],
        createdAt: '2026-12-01T10:00:00+08:00',
        updatedAt: '2026-12-02T10:00:00+08:00',
      },
    ];

    server.use(
      http.get('*/api/admin/tags', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { list: tags, total: 2, page: 1, pageSize: 10 },
        }),
      ),
      http.put('*/api/admin/tags/:id', async ({ request }) => {
        updatePayload = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: { ...tags[0], name: String(updatePayload.name) },
        });
      }),
      http.post('*/api/admin/tags/merge', async ({ request }) => {
        mergePayload = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json({
          code: 0,
          message: 'ok',
          data: {
            id: '202',
            name: 'JavaScript',
            postCount: 8,
            questionCount: 2,
            active: true,
            description: '标准名称',
            followerCount: 1,
            following: null,
          },
        });
      }),
    );

    renderWithProviders(<AdminTagsPage />);
    expect(await screen.findByText('JS')).toBeInTheDocument();

    // 非空标签 JS 禁用删除，空标签 JavaScript 允许删除
    const deleteButtons = screen.getAllByRole('button', { name: '删除' });
    expect(deleteButtons[0]).toBeDisabled();
    expect(deleteButtons[1]).toBeEnabled();

    // 编辑改名并勾选 keepOldNameAsAlias
    const editButtons = screen.getAllByRole('button', { name: '编辑' });
    await user.click(editButtons[0]);
    const editDialog = screen.getByRole('dialog', { name: '编辑标签' });
    const nameInput = within(editDialog).getByLabelText(/标签名称/);
    await user.clear(nameInput);
    await user.type(nameInput, 'ECMAScript');
    await user.click(within(editDialog).getByRole('checkbox'));
    await user.click(within(editDialog).getByRole('button', { name: '保存' }));

    await waitFor(() => {
      expect(updatePayload).toEqual({
        name: 'ECMAScript',
        description: '前端脚本',
        keepOldNameAsAlias: true,
      });
    });

    // 标签合并：禁止源/目标选同一 ID，选不同 ID 后二次确认成功
    await user.click(screen.getByRole('button', { name: '合并标签' }));
    const mergeDialog = screen.getByRole('dialog', { name: '合并标签' });
    const sourceSelect = within(mergeDialog).getByLabelText(/源标签/);
    const targetSelect = within(mergeDialog).getByLabelText(/目标标签/);

    await waitFor(() => {
      expect(
        within(sourceSelect).getByRole('option', { name: /JS/ }),
      ).toBeInTheDocument();
      expect(
        within(targetSelect).getByRole('option', { name: /JS/ }),
      ).toBeInTheDocument();
    });

    await user.selectOptions(sourceSelect, '201');
    await user.selectOptions(targetSelect, '201');
    await user.click(
      within(mergeDialog).getByRole('button', { name: '下一步确认合并' }),
    );
    expect(
      screen.getByText(/源标签与目标标签不能相同/),
    ).toBeInTheDocument();
    expect(mergePayload).toBeNull();

    await user.selectOptions(targetSelect, '202');
    await user.click(
      within(mergeDialog).getByRole('button', { name: '下一步确认合并' }),
    );
    await user.click(
      await screen.findByRole('button', { name: '确认不可逆合并' }),
    );

    await waitFor(() => {
      expect(mergePayload).toEqual({
        sourceTagId: '201',
        targetTagId: '202',
      });
    });
  });

  it('/admin/badges 保护系统内置徽章，并支持自定义徽章 CRUD 与手动颁撤', async () => {
    loginAdmin();
    const user = userEvent.setup();

    let createdBadge: Record<string, unknown> | null = null;
    let grantPayload: Record<string, unknown> | null = null;
    let revokedQuery: string | null = null;

    const badges = [
      {
        id: '1',
        code: 'FIRST_POST',
        name: '初试啼声',
        description: '发布第 1 篇帖子',
        icon: '✍️',
        sortOrder: 10,
        isSystem: true,
        isActive: true,
        holderCount: 42,
        createdAt: '2026-11-01T00:00:00+08:00',
        updatedAt: '2026-11-01T00:00:00+08:00',
      },
      {
        id: '9',
        code: 'HACKATHON_TOP',
        name: '黑客松优胜',
        description: '社区比赛奖项',
        icon: '🏆',
        sortOrder: 90,
        isSystem: false,
        isActive: true,
        holderCount: 0,
        createdAt: '2026-12-01T00:00:00+08:00',
        updatedAt: '2026-12-01T00:00:00+08:00',
      },
    ];

    server.use(
      http.get('*/api/admin/badges', () =>
        HttpResponse.json({ code: 0, message: 'ok', data: badges }),
      ),
      http.post('*/api/admin/badges', async ({ request }) => {
        createdBadge = (await request.json()) as Record<string, unknown>;
        const next = {
          id: '10',
          code: String(createdBadge.code),
          name: String(createdBadge.name),
          description: String(createdBadge.description),
          icon: String(createdBadge.icon),
          sortOrder: Number(createdBadge.sortOrder ?? 0),
          isSystem: false,
          isActive: Boolean(createdBadge.isActive ?? true),
          holderCount: 0,
          createdAt: '2026-12-07T12:00:00+08:00',
          updatedAt: '2026-12-07T12:00:00+08:00',
        };
        badges.push(next);
        return HttpResponse.json({ code: 0, message: 'ok', data: next });
      }),
      http.get('*/api/badges', () =>
        HttpResponse.json({
          code: 0,
          message: 'ok',
          data: [
            {
              code: 'FIRST_POST',
              name: '初试啼声',
              description: '发布第 1 篇帖子',
              icon: '✍️',
              earned: true,
              earnedAt: '2026-12-02T10:00:00+08:00',
            },
            {
              code: 'HACKATHON_TOP',
              name: '黑客松优胜',
              description: '社区比赛奖项',
              icon: '🏆',
              earned: false,
              earnedAt: null,
            },
          ],
        }),
      ),
      http.post('*/api/admin/users/:userId/badges', async ({ request }) => {
        grantPayload = (await request.json()) as Record<string, unknown>;
        return HttpResponse.json({ code: 0, message: 'ok', data: true });
      }),
      http.delete(
        '*/api/admin/users/:userId/badges/:badgeCode',
        ({ request }) => {
          revokedQuery = new URL(request.url).searchParams.get('reason');
          return HttpResponse.json({ code: 0, message: 'ok', data: null });
        },
      ),
    );

    renderWithProviders(<AdminBadgesPage />);
    expect(await screen.findByText('初试啼声')).toBeInTheDocument();

    // 系统内置徽章 FIRST_POST 禁用删除；自定义无人持有徽章 HACKATHON_TOP 可删除
    expect(
      screen.getByRole('button', { name: '删除徽章 FIRST_POST' }),
    ).toBeDisabled();
    expect(
      screen.getByRole('button', { name: '删除徽章 HACKATHON_TOP' }),
    ).toBeEnabled();

    // 编辑系统内置徽章：code 只读且 isActive 勾选框禁用
    const editButtons = screen.getAllByRole('button', { name: '编辑' });
    await user.click(editButtons[0]);
    const editDialog = screen.getByRole('dialog', { name: '编辑徽章' });
    expect(within(editDialog).getByLabelText(/唯一编码/)).toBeDisabled();
    expect(within(editDialog).getByRole('checkbox')).toBeDisabled();
    await user.click(
      within(editDialog).getByRole('button', { name: '取消' }),
    );

    // 新建自定义徽章
    await user.click(screen.getByRole('button', { name: '新建徽章' }));
    const createDialog = screen.getByRole('dialog', {
      name: '新建自定义徽章',
    });
    await user.type(
      within(createDialog).getByLabelText(/唯一编码/),
      'COMMUNITY_STAR',
    );
    await user.type(within(createDialog).getByLabelText(/展示名称/), '社区之星');
    await user.type(
      within(createDialog).getByLabelText(/获得条件说明/),
      '年度贡献者',
    );
    await user.click(within(createDialog).getByRole('button', { name: '保存' }));

    await waitFor(() => {
      expect(createdBadge).toMatchObject({
        code: 'COMMUNITY_STAR',
        name: '社区之星',
        isActive: true,
      });
    });

    // 打开手动授予/撤销弹窗，查询用户 1001 并执行授予与撤销
    await user.click(
      screen.getByRole('button', { name: /手动授予 \/ 撤销徽章/ }),
    );
    const modal = screen.getByRole('dialog', {
      name: '人工授予与撤销徽章',
    });
    await user.type(within(modal).getByLabelText('目标用户 ID'), '1001');
    await user.click(within(modal).getByRole('button', { name: /查询持有状态/ }));

    await waitFor(() => {
      expect(within(modal).getByText('初试啼声')).toBeInTheDocument();
    });

    await user.selectOptions(
      within(modal).getByLabelText(/选择徽章/),
      'HACKATHON_TOP',
    );
    await user.type(within(modal).getByLabelText(/授予原因/), '竞赛一等奖');
    await user.click(within(modal).getByRole('button', { name: /确认授予/ }));

    await waitFor(() => {
      expect(grantPayload).toEqual({
        badgeCode: 'HACKATHON_TOP',
        reason: '竞赛一等奖',
      });
    });

    await user.type(within(modal).getByLabelText(/撤销原因/), '误发收回');
    await user.click(within(modal).getByRole('button', { name: '撤销' }));
    await user.click(
      await screen.findByRole('button', { name: '确认撤销' }),
    );

    await waitFor(() => {
      expect(revokedQuery).toBe('误发收回');
    });
  });
});
