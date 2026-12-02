package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.PropertyAssetPolicy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PropertyAssetPolicyRepository extends JpaRepository<PropertyAssetPolicy, UUID> {

    Optional<PropertyAssetPolicy> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    Optional<PropertyAssetPolicy> findTopByPropertyIdOrderByPolicyVersionDesc(UUID propertyId);

    Optional<PropertyAssetPolicy> findTopByPropertyIdAndEffectiveDateLessThanEqualOrderByPolicyVersionDesc(
            UUID propertyId,
            LocalDate effectiveDate
    );

    List<PropertyAssetPolicy> findByPropertyIdOrderByPolicyVersionDesc(UUID propertyId);
}
