package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.OwnerCapitalContribution;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OwnerCapitalContributionRepository extends JpaRepository<OwnerCapitalContribution, UUID> {

    List<OwnerCapitalContribution> findByPropertyIdOrderByAccountingDateAscPostedAtAsc(UUID propertyId);

    List<OwnerCapitalContribution> findByPropertyIdAndOwnerIdOrderByAccountingDateAscPostedAtAsc(UUID propertyId, UUID ownerId);

    Optional<OwnerCapitalContribution> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    @Query(value = "SELECT nextval('owner_capital_contribution_number_seq')", nativeQuery = true)
    Long getNextContributionSequenceValue();

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
