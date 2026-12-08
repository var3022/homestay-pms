package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.request.FinanceBankAccountCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankAccountStatusUpdateRequest;
import com.homestay.pms_backend.dto.response.FinanceBankAccountResponse;

import java.util.List;
import java.util.UUID;

public interface FinanceBankAccountService {

    List<FinanceBankAccountResponse> listBankAccounts(UUID propertyId);

    FinanceBankAccountResponse getBankAccount(UUID propertyId, UUID bankAccountId);

    FinanceBankAccountResponse registerBankAccount(UUID propertyId, FinanceBankAccountCreateRequest request);

    FinanceBankAccountResponse updateBankAccountStatus(
            UUID propertyId,
            UUID bankAccountId,
            FinanceBankAccountStatusUpdateRequest request
    );
}
