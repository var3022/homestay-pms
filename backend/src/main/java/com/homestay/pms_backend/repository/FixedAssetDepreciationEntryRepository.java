package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.FixedAssetDepreciationEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface FixedAssetDepreciationEntryRepository extends JpaRepository<FixedAssetDepreciationEntry, UUID> {

    Optional<FixedAssetDepreciationEntry> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    Optional<FixedAssetDepreciationEntry> findByPropertyIdAndFixedAssetIdAndDepreciationMonth(
            UUID propertyId,
            UUID fixedAssetId,
            LocalDate depreciationMonth
    );

    List<FixedAssetDepreciationEntry> findByPropertyIdAndFixedAssetIdOrderByDepreciationMonthAsc(
            UUID propertyId,
            UUID fixedAssetId
    );

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
