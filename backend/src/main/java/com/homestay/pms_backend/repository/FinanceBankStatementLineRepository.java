package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.FinanceBankStatementLine;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface FinanceBankStatementLineRepository extends JpaRepository<FinanceBankStatementLine, UUID> {

    Page<FinanceBankStatementLine> findByImportBatchIdOrderByLineSequenceAsc(UUID importBatchId, Pageable pageable);

    @Query("""
            SELECT l
            FROM FinanceBankStatementLine l
            JOIN FinanceBankStatementImport b ON b.id = l.importBatchId
            WHERE l.propertyId = :propertyId
              AND l.bankAccountId = :bankAccountId
              AND b.status = com.homestay.pms_backend.enums.StatementImportStatus.SEALED
              AND l.rowFingerprint IN :fingerprints
            ORDER BY l.transactionDate ASC, l.lineSequence ASC
            """)
    List<FinanceBankStatementLine> findSealedDuplicates(
            @Param("propertyId") UUID propertyId,
            @Param("bankAccountId") UUID bankAccountId,
            @Param("fingerprints") Collection<String> fingerprints
    );
}
