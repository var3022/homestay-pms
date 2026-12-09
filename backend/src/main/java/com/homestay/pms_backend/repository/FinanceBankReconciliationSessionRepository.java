package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.FinanceBankReconciliationSession;
import com.homestay.pms_backend.enums.ReconciliationSessionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface FinanceBankReconciliationSessionRepository extends JpaRepository<FinanceBankReconciliationSession, UUID> {

    Optional<FinanceBankReconciliationSession> findByIdAndPropertyIdAndBankAccountId(
            UUID id,
            UUID propertyId,
            UUID bankAccountId
    );

    Optional<FinanceBankReconciliationSession> findByPropertyIdAndBankAccountIdAndIdempotencyKey(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey
    );

    Page<FinanceBankReconciliationSession> findByPropertyIdAndBankAccountIdOrderByPeriodEndDescIdAsc(
            UUID propertyId,
            UUID bankAccountId,
            Pageable pageable
    );

    Page<FinanceBankReconciliationSession> findByPropertyIdAndBankAccountIdAndStatusOrderByPeriodEndDescIdAsc(
            UUID propertyId,
            UUID bankAccountId,
            ReconciliationSessionStatus status,
            Pageable pageable
    );
}
