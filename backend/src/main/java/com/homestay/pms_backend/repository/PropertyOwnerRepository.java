package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.PropertyOwner;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PropertyOwnerRepository extends JpaRepository<PropertyOwner, UUID> {

    List<PropertyOwner> findByPropertyIdOrderByOwnerNameAsc(UUID propertyId);

    Optional<PropertyOwner> findByPropertyIdAndOwnerNameIgnoreCase(UUID propertyId, String ownerName);
}
