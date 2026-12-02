package com.stellarloft.governance.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.lexicon.SensitiveWordSnapshotSupplier;
import com.stellarloft.governance.dto.SensitiveWordBatchImportRequest;
import com.stellarloft.governance.dto.SensitiveWordBatchStatusRequest;
import com.stellarloft.governance.dto.SensitiveWordCreateRequest;
import com.stellarloft.governance.dto.SensitiveWordDeactivateRequest;
import com.stellarloft.governance.dto.SensitiveWordQuery;
import com.stellarloft.governance.dto.SensitiveWordUpdateRequest;
import com.stellarloft.governance.vo.AdminSensitiveWordItem;
import com.stellarloft.governance.vo.SensitiveWordBatchImportResponse;
import com.stellarloft.governance.vo.SensitiveWordBatchStatusResponse;
import com.stellarloft.governance.vo.SensitiveWordDryRunResponse;
import com.stellarloft.governance.vo.SensitiveWordLexiconStatusResponse;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;

/**
 * 动态敏感词词库治理（全站唯一真相源）。
 *
 * <p><b>为什么本接口直接继承 {@link SensitiveWordSnapshotSupplier}</b>：治理服务既是词库的
 * 写入方，也是词库的读取方。它把 {@code /internal/sensitive-words/snapshot} 暴露给别的服务，
 * 而自己也需要同一份快照来喂本机内核（管理员改完词要立刻能在 {@code /test} 里看到效果）。
 * 让实现类同时充当本机 Supplier，就不必再写一个只做转手的适配 Bean——两者读的是同一份
 * 数据（版本表 + 启用词条），拆开只会多一处可能漂移的实现。
 *
 * <p><b>所有写方法的锁序完全一致</b>（这是版本号不倒挂的根基）：
 * <ol>
 *   <li>{@code SELECT version FROM t_sensitive_word_meta WHERE id = 1 FOR UPDATE} 拿排他行锁；</li>
 *   <li>读目标行 / 校验 / 判幂等（无变化直接返回，<b>不递增、不审计、不广播</b>）；</li>
 *   <li>CRUD；</li>
 *   <li>{@code version + 1}；</li>
 *   <li>同事务写 {@code SENSITIVE_WORD_*} 审计；</li>
 *   <li>同事务读全量启用词条构造快照；</li>
 *   <li>提交后：本机 {@code applySnapshot} → 广播 {@code {version}}。</li>
 * </ol>
 *
 * <p><b>读方法一律 {@code @Transactional(readOnly = true)}</b>：走读池，且
 * {@code /snapshot} 的「版本号 + 词条」必须在同一个只读事务里读出，才能在 InnoDB
 * {@code REPEATABLE READ} 下共享同一个 ReadView，杜绝「拿到 v10 的版本号却混进 v11 半截数据」。
 */
public interface SensitiveWordService extends SensitiveWordSnapshotSupplier {

    /** 后台分页（仅 ADMIN）；按 {@code updated_at DESC, id DESC} 倒序 */
    PageResult<AdminSensitiveWordItem> adminPage(SensitiveWordQuery query, int page, int pageSize);

    /** 单条详情；不存在抛 {@code 404/20004} */
    AdminSensitiveWordItem detail(Long id);

    /** 新建；归一化冲突抛 {@code 409/20007} */
    AdminSensitiveWordItem create(Long operatorId, SensitiveWordCreateRequest request);

    /** 编辑（覆盖词面 / 分类 / 匹配模式 / 备注）；不存在 {@code 404}，撞他人行 {@code 409} */
    AdminSensitiveWordItem update(Long operatorId, Long id, SensitiveWordUpdateRequest request);

    /** 启用（幂等：已是启用态时不递增版本、不写审计、不广播） */
    AdminSensitiveWordItem activate(Long operatorId, Long id);

    /** 停用（幂等）；{@code request} 可空，其 {@code reason} 进审计 */
    AdminSensitiveWordItem deactivate(Long operatorId, Long id, SensitiveWordDeactivateRequest request);

    /** 物理删除（释放唯一键，同名词之后可重新录入）；不存在 {@code 404} */
    void delete(Long operatorId, Long id);

    /** 批量导入：单事务、最多递增一次版本、一条审计、一次广播 */
    SensitiveWordBatchImportResponse batchImport(Long operatorId, SensitiveWordBatchImportRequest request);

    /** 批量启停：仅真正翻转状态的行计入 {@code updated} */
    SensitiveWordBatchStatusResponse batchStatus(Long operatorId, SensitiveWordBatchStatusRequest request);

    /** 管理员试词（只读诊断，绝不落库、绝不写日志） */
    SensitiveWordDryRunResponse dryRun(String text);

    /** 状态巡检：数据库版本 vs 本机内核版本并排 */
    SensitiveWordLexiconStatusResponse status();

    /** 管理员手动重载：本机强制重建 + 广播当前版本 + 写 {@code SENSITIVE_WORD_RELOAD} 审计 */
    SensitiveWordLexiconStatusResponse reload(Long operatorId);

    /**
     * 快照读取（{@code GET /internal/sensitive-words/snapshot} 的服务端实现）。
     *
     * @param afterVersion 调用方当前版本；{@code < 0} 表示强制要全量
     * @return {@code changed=false} 时 {@code words} 必为空列表
     */
    SensitiveWordSnapshot snapshot(long afterVersion);
}
