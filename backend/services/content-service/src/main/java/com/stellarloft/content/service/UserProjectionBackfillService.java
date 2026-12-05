package com.stellarloft.content.service;

import com.stellarloft.content.client.UserFacade;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 用户投影全量回填（一次性运维动作）。
 *
 * <p>切库前 content 库是空的：先由 identity 导出全量用户快照（按 id 游标分页），
 * 再逐条走与实时事件完全相同的 {@link ContentUserProjectionService#apply} 路径，
 * 因此 version / 幂等语义与线上一致，不会出现「回填绕过校验」的旁路。
 *
 * <p>可重复执行：version 单调保护让重复回填等价于无操作。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserProjectionBackfillService {

    private final UserFacade userFacade;
    private final ContentUserProjectionService projectionService;

    /**
     * @return 实际写入 / 刷新的投影条数
     */
    public int backfill(int batchSize) {
        int safeBatch = Math.max(1, Math.min(batchSize, 500));
        long afterId = 0;
        int total = 0;
        while (true) {
            List<UserProfileSyncedEvent> page = userFacade.projectionPage(afterId, safeBatch);
            if (page == null || page.isEmpty()) {
                break;
            }
            for (UserProfileSyncedEvent event : page) {
                projectionService.apply(event);
            }
            total += page.size();
            afterId = page.get(page.size() - 1).userId();
            if (page.size() < safeBatch) {
                break;
            }
        }
        log.info("用户投影回填完成: rows={}", total);
        return total;
    }
}
