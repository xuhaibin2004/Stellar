package com.stellarloft.identity.api;

/**
 * 账号注销的清理参与者（identity 编排，各数据所有者实现）。
 *
 * <p>注销编排方（{@code AccountDeletionServiceImpl}）只负责按 {@link #order()} 升序依次调用，
 * 不再持有任何他域 Mapper；每个参与者清自己的表，失败即整体回滚（mail 侧保持 fail-open）。
 *
 * <p>约束：
 * <ul>
 *   <li>所有参与者与编排方<b>同一事务</b>执行，传播行为默认 REQUIRED。</li>
 *   <li>order 必须唯一且稳定；顺序错误会导致外键 / 计数异常。</li>
 *   <li>{@code name()} 只用于日志与门禁断言，不含 PII。</li>
 * </ul>
 */
public interface UserDeletionParticipant {

    /** 执行顺序，升序；不同参与者不得重复 */
    int order();

    /** 参与者名称（日志 / 门禁用） */
    String name();

    /** 清理该用户的全部数据；异常向上抛出以触发整体回滚 */
    void deleteUserData(Long userId);
}
