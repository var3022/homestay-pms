package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.GuestAdvanceReceipt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GuestAdvanceReceiptRepository extends JpaRepository<GuestAdvanceReceipt, UUID> {

    List<GuestAdvanceReceipt> findByPropertyIdAndFolioIdOrderByReceivedAtAsc(UUID propertyId, UUID folioId);

    Optional<GuestAdvanceReceipt> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    Optional<GuestAdvanceReceipt> findByIdAndPropertyId(UUID id, UUID propertyId);

    @Query(value = "SELECT nextval('guest_advance_receipt_number_seq')", nativeQuery = true)
    Long getNextReceiptSequenceValue();

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
