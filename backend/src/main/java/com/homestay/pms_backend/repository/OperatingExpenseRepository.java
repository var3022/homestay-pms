package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.OperatingExpense;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OperatingExpenseRepository extends JpaRepository<OperatingExpense, UUID> {

    List<OperatingExpense> findByPropertyIdOrderByAccountingDateAscPostedAtAsc(UUID propertyId);

    List<OperatingExpense> findByPropertyIdAndVendorIdOrderByAccountingDateAscPostedAtAsc(UUID propertyId, UUID vendorId);

    Optional<OperatingExpense> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    @Query(value = "SELECT nextval('operating_expense_number_seq')", nativeQuery = true)
    Long getNextExpenseSequenceValue();

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
