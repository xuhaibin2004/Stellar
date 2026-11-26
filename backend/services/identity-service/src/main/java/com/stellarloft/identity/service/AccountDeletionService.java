package com.stellarloft.identity.service;

import com.stellarloft.identity.vo.AccountDeletionConfirmInfoResponse;
import com.stellarloft.identity.vo.AccountDeletionConfirmResponse;
import com.stellarloft.identity.dto.AccountDeletionRequestRequest;
import com.stellarloft.identity.vo.AccountDeletionRequestResponse;
import com.stellarloft.identity.vo.AccountDeletionStatusResponse;

/** 账号注销接口（185–189）。确认即最终生效，本轮不做恢复期。 */
public interface AccountDeletionService {

    AccountDeletionRequestResponse request(Long userId, AccountDeletionRequestRequest request);

    AccountDeletionRequestResponse resend(Long userId);

    AccountDeletionStatusResponse status(Long userId);

    void cancel(Long userId);

    AccountDeletionConfirmInfoResponse confirmInfo(String token);

    AccountDeletionConfirmResponse confirm(String token);
}