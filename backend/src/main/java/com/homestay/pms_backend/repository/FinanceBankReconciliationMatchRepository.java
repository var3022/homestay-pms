package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.FinanceBankReconciliationMatch;
import com.homestay.pms_backend.enums.ReconciliationMatchStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface FinanceBankReconciliationMatchRepository extends JpaRepository<FinanceBankReconciliationMatch, UUID> {

    Optional<FinanceBankReconciliationMatch> findByIdAndPropertyIdAndBankAccountId(
            UUID id,
            UUID propertyId,
            UUID bankAccountId
    );

    Optional<FinanceBankReconciliationMatch> findByPropertyIdAndBankAccountIdAndIdempotencyKey(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey
    );

    Page<FinanceBankReconciliationMatch> findByPropertyIdAndBankAccountIdOrderByConfirmedAtDescIdAsc(
            UUID propertyId,
            UUID bankAccountId,
            Pageable pageable
    );

    Page<FinanceBankReconciliationMatch> findByPropertyIdAndBankAccountIdAndStatusOrderByConfirmedAtDescIdAsc(
            UUID propertyId,
            UUID bankAccountId,
            ReconciliationMatchStatus status,
            Pageable pageable
    );
}
