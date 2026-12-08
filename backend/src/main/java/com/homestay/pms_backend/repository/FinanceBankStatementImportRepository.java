package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.FinanceBankStatementImport;
import com.homestay.pms_backend.enums.StatementImportStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface FinanceBankStatementImportRepository extends JpaRepository<FinanceBankStatementImport, UUID> {

    Optional<FinanceBankStatementImport> findByIdAndPropertyIdAndBankAccountId(
            UUID id,
            UUID propertyId,
            UUID bankAccountId
    );

    Optional<FinanceBankStatementImport> findByPropertyIdAndBankAccountIdAndIdempotencyKey(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey
    );

    Optional<FinanceBankStatementImport> findByPropertyIdAndBankAccountIdAndSourceFileSha256AndStatusNot(
            UUID propertyId,
            UUID bankAccountId,
            String sourceFileSha256,
            StatementImportStatus excludedStatus
    );

    Page<FinanceBankStatementImport> findByPropertyIdAndBankAccountIdOrderByStatementFromDescCreatedAtDesc(
            UUID propertyId,
            UUID bankAccountId,
            Pageable pageable
    );
}
