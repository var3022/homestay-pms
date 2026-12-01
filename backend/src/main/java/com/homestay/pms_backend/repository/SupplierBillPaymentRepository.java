package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.SupplierBillPayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SupplierBillPaymentRepository extends JpaRepository<SupplierBillPayment, UUID> {

    List<SupplierBillPayment> findByPropertyIdAndOperatingExpenseIdOrderByPaymentDateAscPostedAtAsc(
            UUID propertyId,
            UUID operatingExpenseId
    );

    Optional<SupplierBillPayment> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    @Query(value = "SELECT nextval('supplier_bill_payment_number_seq')", nativeQuery = true)
    Long getNextPaymentSequenceValue();

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
