package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.FixedAsset;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface FixedAssetRepository extends JpaRepository<FixedAsset, UUID> {

    Optional<FixedAsset> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    Optional<FixedAsset> findByIdAndPropertyId(UUID id, UUID propertyId);

    List<FixedAsset> findByPropertyIdOrderByPostedAtDesc(UUID propertyId);

    @Query(value = "SELECT nextval('fixed_asset_number_seq')", nativeQuery = true)
    Long getNextAssetSequenceValue();

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
