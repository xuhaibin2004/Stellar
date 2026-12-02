package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.dto.AdminLogQuery;
import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.vo.AdminLogItem;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.SystemOperator;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 后台操作日志的「系统自动」适配。
 *
 * <p>系统操作人（约定 ID 0）不是真实用户：既不该拿它去反查昵称（多一次无谓 RPC），
 * 也不能让它在界面上显示成空白操作人。
 */
class ModerationLogServiceImplTest {

    private final ModerationLogMapper mapper = mock(ModerationLogMapper.class);
    private final UserFacade userFacade = mock(UserFacade.class);
    private final ModerationLogServiceImpl service = new ModerationLogServiceImpl(mapper, userFacade);

    @Test
    void systemOperatorRendersAsSystemAutomaticWithoutRemoteLookup() {
        ModerationLog auto = row(1L, SystemOperator.ID, ModerationAction.USER_AUTO_UNBAN, 7L);
        stubPage(auto);

        PageResult<AdminLogItem> page = service.adminPage(AdminLogQuery.of("USER", null, null, null, null, null, null), 1, 10);

        AdminLogItem item = page.list().get(0);
        assertThat(item.operator().id()).isEqualTo(SystemOperator.ID);
        assertThat(item.operator().nickname()).isEqualTo(SystemOperator.DISPLAY_NAME);
        assertThat(item.operator().avatarUrl()).isNull();
        // 系统 ID 必须被排除，否则会对 0 发起一次必然落空的批量查询
        verify(userFacade, never()).findBriefs(anyCollection());
    }

    @Test
    void mixedPageOnlyLooksUpRealOperators() {
        ModerationLog auto = row(1L, SystemOperator.ID, ModerationAction.USER_AUTO_UNMUTE, 7L);
        ModerationLog manual = row(2L, 9L, ModerationAction.USER_UNBAN, 8L);
        stubPage(auto, manual);
        when(userFacade.findBriefs(any())).thenReturn(Map.of(9L,
                new UserBrief(9L, "mod", "版主", null, "MODERATOR")));

        PageResult<AdminLogItem> page = service.adminPage(AdminLogQuery.of("USER", null, null, null, null, null, null), 1, 10);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<Long>> captor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(userFacade).findBriefs(captor.capture());
        assertThat(captor.getValue()).containsExactly(9L);

        assertThat(page.list().get(0).operator().nickname()).isEqualTo(SystemOperator.DISPLAY_NAME);
        assertThat(page.list().get(1).operator().nickname()).isEqualTo("版主");
    }

    @Test
    void allSystemPageSkipsTheRemoteCallEntirely() {
        stubPage(row(1L, SystemOperator.ID, ModerationAction.USER_AUTO_UNBAN, 7L),
                row(2L, SystemOperator.ID, ModerationAction.USER_AUTO_UNMUTE, 8L));

        service.adminPage(AdminLogQuery.of(null, SystemOperator.ID, null, null, null, null, null), 1, 10);

        verify(userFacade, never()).findBriefs(any());
    }

    private void stubPage(ModerationLog... rows) {
        Page<ModerationLog> page = new Page<>(1, 10);
        page.setRecords(List.of(rows));
        page.setTotal(rows.length);
        when(mapper.selectPage(any(), any())).thenReturn(page);
    }

    private static ModerationLog row(long id, long operatorId, String action, long targetId) {
        ModerationLog row = new ModerationLog();
        row.setId(id);
        row.setOperatorId(operatorId);
        row.setAction(action);
        row.setTargetType("USER");
        row.setTargetId(targetId);
        row.setStatus("SUCCESS");
        row.setCreatedAt(LocalDateTime.of(2026, 11, 26, 12, 0));
        return row;
    }
}
