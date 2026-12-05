package com.stellarloft.mail.service.impl;

import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.EmailPreferenceMapper;
import com.stellarloft.mail.map.EmailSuppressionMapper;
import com.stellarloft.mail.map.EmailUnsubscribeTokenMapper;
import com.stellarloft.mail.client.IdentityMailUserClient;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.support.TestTransactionTemplate;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MailAccountCleanupServiceImplTest {

    private final EmailPreferenceMapper preferenceMapper = mock(EmailPreferenceMapper.class);
    private final EmailOutboxMapper outboxMapper = mock(EmailOutboxMapper.class);
    private final EmailUnsubscribeTokenMapper tokenMapper = mock(EmailUnsubscribeTokenMapper.class);
    private final EmailSuppressionMapper suppressionMapper = mock(EmailSuppressionMapper.class);
    private final IdentityMailUserClient directoryMapper = mock(IdentityMailUserClient.class);
    private final MailAccountCleanupServiceImpl service = new MailAccountCleanupServiceImpl(
            preferenceMapper, outboxMapper, tokenMapper, suppressionMapper, directoryMapper,
            TestTransactionTemplate.create());

    @Test
    void deletesOutboxAndUserMailData() {
        MailUserView view = new MailUserView();
        view.setEmail("User@Example.com");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(view));

        service.deleteUserMailData(7L);

        verify(outboxMapper).deleteByUserId(7L);
        verify(preferenceMapper).delete(any());
        verify(tokenMapper).delete(any());
        verify(suppressionMapper).delete(any());
    }

    /**
     * P0-3a：V40 的匿名注册验证码行 {@code user_id IS NULL}，按 user_id 删不到，
     * 必须再用「归一化小写邮箱」删一次，否则明文 to_email + 验证码滞留。
     */
    @Test
    void deletesAnonymousRegistrationCodeRowsByNormalizedEmail() {
        MailUserView view = new MailUserView();
        view.setEmail("  User.Name@Example.COM ");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(view));

        service.deleteUserMailData(7L);

        verify(outboxMapper).deleteByUserId(7L);
        verify(outboxMapper).deleteAnonymousByEmail("user.name@example.com");
    }

    @Test
    void skipsAnonymousCleanupWhenDirectoryHasNoEmail() {
        MailUserView view = new MailUserView();
        view.setEmail("   ");
        when(directoryMapper.findById(7L)).thenReturn(Optional.of(view));

        service.deleteUserMailData(7L);

        verify(outboxMapper).deleteByUserId(7L);
        verify(outboxMapper, never()).deleteAnonymousByEmail(any());
    }

    @Test
    void skipsAnonymousCleanupWhenUserDirectoryRowIsMissing() {
        when(directoryMapper.findById(7L)).thenReturn(Optional.empty());

        service.deleteUserMailData(7L);

        verify(outboxMapper).deleteByUserId(7L);
        verify(outboxMapper, never()).deleteAnonymousByEmail(any());
    }

    @Test
    void nullUserIdIsNoOp() {
        service.deleteUserMailData(null);

        verify(directoryMapper, never()).findById(any());
        verify(outboxMapper, never()).deleteByUserId(any());
        verify(outboxMapper, never()).deleteAnonymousByEmail(any());
    }
}
