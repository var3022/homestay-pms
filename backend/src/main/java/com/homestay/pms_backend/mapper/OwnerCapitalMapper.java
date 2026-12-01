package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.OwnerCapitalContributionResponse;
import com.homestay.pms_backend.dto.response.PropertyOwnerResponse;
import com.homestay.pms_backend.entity.OwnerCapitalContribution;
import com.homestay.pms_backend.entity.PropertyOwner;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Component
public class OwnerCapitalMapper {

    public PropertyOwnerResponse toOwnerResponse(PropertyOwner owner, BigDecimal totalCapitalContributed) {
        PropertyOwnerResponse resp = new PropertyOwnerResponse();
        resp.setId(owner.getId());
        resp.setPropertyId(owner.getPropertyId());
        resp.setOwnerName(owner.getOwnerName());
        resp.setContactEmail(owner.getContactEmail());
        resp.setContactPhone(owner.getContactPhone());
        resp.setActive(owner.isActive());
        resp.setTotalCapitalContributed(
                totalCapitalContributed != null
                        ? totalCapitalContributed.setScale(2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
        );
        resp.setCreatedAt(owner.getCreatedAt());
        resp.setCreatedBy(owner.getCreatedBy());
        resp.setUpdatedAt(owner.getUpdatedAt());
        resp.setUpdatedBy(owner.getUpdatedBy());
        return resp;
    }

    public OwnerCapitalContributionResponse toContributionResponse(
            OwnerCapitalContribution contribution,
            String ownerName,
            String debitAccountCode,
            String creditAccountCode,
            String journalEntryNumber
    ) {
        OwnerCapitalContributionResponse resp = new OwnerCapitalContributionResponse();
        resp.setId(contribution.getId());
        resp.setPropertyId(contribution.getPropertyId());
        resp.setOwnerId(contribution.getOwnerId());
        resp.setOwnerName(ownerName);
        resp.setContributionNumber(contribution.getContributionNumber());
        resp.setContributionMethod(contribution.getContributionMethod());
        resp.setAmount(contribution.getAmount());
        resp.setCurrency(contribution.getCurrency());
        resp.setTransactionDate(contribution.getTransactionDate());
        resp.setAccountingDate(contribution.getAccountingDate());
        resp.setStatus(contribution.getStatus());
        resp.setVerificationMode(contribution.getVerificationMode());
        resp.setExternalReference(contribution.getExternalReference());
        resp.setVerifiedAt(contribution.getVerifiedAt());
        resp.setVerifiedBy(contribution.getVerifiedBy());
        resp.setVerificationNotes(contribution.getVerificationNotes());
        resp.setDebitAccountId(contribution.getDebitAccountId());
        resp.setDebitAccountCode(debitAccountCode);
        resp.setCreditAccountId(contribution.getCreditAccountId());
        resp.setCreditAccountCode(creditAccountCode);
        resp.setJournalEntryId(contribution.getJournalEntryId());
        resp.setJournalEntryNumber(journalEntryNumber);
        resp.setIdempotencyKey(contribution.getIdempotencyKey());
        resp.setPostedAt(contribution.getPostedAt());
        resp.setCreatedAt(contribution.getCreatedAt());
        resp.setCreatedBy(contribution.getCreatedBy());
        return resp;
    }
}
