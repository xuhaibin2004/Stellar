package com.stellarloft.mail.support;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 单测用 {@link TransactionTemplate}：不连库，只保证 {@code execute} 里的 lambda 真的被执行。
 *
 * <p>Service 把事务边界收窄到「单行插入 / 四表删除」后改用编程式事务，
 * 单测不能再靠 Spring 容器提供代理，必须显式注入一个可用的模板。
 */
public final class TestTransactionTemplate {

    private TestTransactionTemplate() {
    }

    public static TransactionTemplate create() {
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new TransactionTemplate(manager);
    }
}
