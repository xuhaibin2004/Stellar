package com.stellarloft.mail.service.impl;

import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.EmailPreferenceMapper;
import com.stellarloft.mail.map.EmailSuppressionMapper;
import com.stellarloft.mail.map.EmailUnsubscribeTokenMapper;
import com.stellarloft.mail.map.MailUserDirectoryMapper;
import com.stellarloft.mail.map.MailUserView;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MailAccountCleanupServiceImplTest {

    private final EmailPreferenceMapper preferenceMapper = mock(EmailPreferenceMapper.class);
    private final EmailOutboxMapper outboxMapper = mock(EmailOutboxMapper.class);
    private final EmailUnsubscribeTokenMapper tokenMapper = mock(EmailUnsubscribeTokenMapper.class);
    private final EmailSuppressionMapper suppressionMapper = mock(EmailSuppressionMapper.class);
    private final MailUserDirectoryMapper directoryMapper = mock(MailUserDirectoryMapper.class);
    private final MailAccountCleanupServiceImpl service = new MailAccountCleanupServiceImpl(
            preferenceMapper, outboxMapper, tokenMapper, suppressionMapper, directoryMapper);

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
}
