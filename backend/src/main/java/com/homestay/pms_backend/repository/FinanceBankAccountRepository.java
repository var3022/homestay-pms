package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.FinanceBankAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FinanceBankAccountRepository extends JpaRepository<FinanceBankAccount, UUID> {

    List<FinanceBankAccount> findAllByPropertyIdOrderByCreatedAtAscIdAsc(UUID propertyId);

    Optional<FinanceBankAccount> findByIdAndPropertyId(UUID id, UUID propertyId);

    boolean existsByPropertyIdAndGlAccountId(UUID propertyId, UUID glAccountId);

    boolean existsByPropertyIdAndAccountLabelIgnoreCase(UUID propertyId, String accountLabel);
}
