package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.PropertyDepreciationPolicy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PropertyDepreciationPolicyRepository extends JpaRepository<PropertyDepreciationPolicy, UUID> {

    Optional<PropertyDepreciationPolicy> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    Optional<PropertyDepreciationPolicy> findTopByPropertyIdAndEffectiveDateLessThanEqualOrderByPolicyVersionDesc(
            UUID propertyId,
            LocalDate effectiveDate
    );

    List<PropertyDepreciationPolicy> findByPropertyIdOrderByPolicyVersionDesc(UUID propertyId);
}
