package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.GuestDepositApplication;
import com.homestay.pms_backend.enums.DepositApplicationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GuestDepositApplicationRepository extends JpaRepository<GuestDepositApplication, UUID> {

    List<GuestDepositApplication> findByPropertyIdAndFolioIdOrderByAppliedAtAsc(UUID propertyId, UUID folioId);

    List<GuestDepositApplication> findByPropertyIdAndAdvanceReceiptIdOrderByAppliedAtAsc(UUID propertyId, UUID advanceReceiptId);

    Optional<GuestDepositApplication> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    @Query(value = "SELECT nextval('guest_deposit_application_number_seq')", nativeQuery = true)
    Long getNextApplicationSequenceValue();

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
