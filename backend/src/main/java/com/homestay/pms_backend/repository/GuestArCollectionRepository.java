package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.GuestArCollection;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GuestArCollectionRepository extends JpaRepository<GuestArCollection, UUID> {

    Optional<GuestArCollection> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    List<GuestArCollection> findByPropertyIdAndFolioIdOrderByCollectedAtAscCreatedAtAsc(UUID propertyId, UUID folioId);

    @Query("SELECT COALESCE(SUM(c.amount), 0) FROM GuestArCollection c WHERE c.folioId = :folioId AND c.status = 'POSTED'")
    BigDecimal sumPostedAmountByFolioId(@Param("folioId") UUID folioId);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM guest_ar_collections
                WHERE property_id = :propertyId
                  AND payment_method = :paymentMethod
                  AND LOWER(BTRIM(external_reference)) = LOWER(BTRIM(:externalReference))
                  AND status = 'POSTED'
            )
            """, nativeQuery = true)
    boolean existsPostedElectronicReference(
            @Param("propertyId") UUID propertyId,
            @Param("paymentMethod") String paymentMethod,
            @Param("externalReference") String externalReference
    );

    @Query(value = "SELECT nextval('guest_ar_collection_number_seq')", nativeQuery = true)
    Long getNextCollectionSequenceValue();

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
