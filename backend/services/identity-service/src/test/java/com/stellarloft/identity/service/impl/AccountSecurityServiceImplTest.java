package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.config.MailClientProperties;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.AccountTokenService;
import com.stellarloft.identity.service.OAuthService;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.support.LoginRateLimiter;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountSecurityServiceImplTest {

    private final UserService userService = mock(UserService.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final AccountTokenService tokenService = mock(AccountTokenService.class);
    private final AccountSecurityServiceImpl service = new AccountSecurityServiceImpl(userService, userMapper,
            tokenService, mock(AccountMailClient.class), mock(LoginRateLimiter.class), mock(PasswordEncoder.class),
            new MailClientProperties(), mock(TwoFactorService.class), mock(OAuthService.class), mock(TransactionTemplate.class));

    @Test
    void emailChangeConfirmationLocksUserBeforeConsumingToken() {
        AccountToken token = new AccountToken();
        token.setId(11L);
        token.setUserId(7L);
        token.setPurpose(AccountTokenPurpose.CHANGE_EMAIL.name());
        token.setNewEmail("new@example.com");
        token.setExpiresAt(LocalDateTime.now().plusHours(1));
        User user = new User();
        user.setId(7L);
        user.setEmail("old@example.com");
        user.setStatus(User.STATUS_ACTIVE);
        when(tokenService.findByRaw("raw")).thenReturn(Optional.of(token));
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);
        when(tokenService.consume(11L)).thenReturn(true);

        service.confirmEmail("raw");

        InOrder order = inOrder(userMapper, tokenService, userService);
        order.verify(userMapper).selectByIdForUpdate(7L);
        order.verify(tokenService).consume(11L);
        order.verify(userService).existsEmail("new@example.com");
        order.verify(userService).updateEmail(eq(7L), eq("new@example.com"), any(LocalDateTime.class));
    }
}
