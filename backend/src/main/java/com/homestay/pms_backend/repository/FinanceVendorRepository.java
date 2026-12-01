package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.FinanceVendor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface FinanceVendorRepository extends JpaRepository<FinanceVendor, UUID> {

    List<FinanceVendor> findByPropertyIdOrderByVendorNameAsc(UUID propertyId);
}
