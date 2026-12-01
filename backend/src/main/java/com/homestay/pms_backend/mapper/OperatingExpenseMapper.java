package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.FinanceVendorResponse;
import com.homestay.pms_backend.dto.response.OperatingExpenseResponse;
import com.homestay.pms_backend.entity.FinanceVendor;
import com.homestay.pms_backend.entity.OperatingExpense;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Component
public class OperatingExpenseMapper {

    public FinanceVendorResponse toVendorResponse(
            FinanceVendor vendor,
            BigDecimal totalExpensesRecognized,
            BigDecimal totalUnpaidBalance
    ) {
        FinanceVendorResponse resp = new FinanceVendorResponse();
        resp.setId(vendor.getId());
        resp.setPropertyId(vendor.getPropertyId());
        resp.setVendorName(vendor.getVendorName());
        resp.setContactEmail(vendor.getContactEmail());
        resp.setContactPhone(vendor.getContactPhone());
        resp.setActive(vendor.isActive());
        resp.setTotalExpensesRecognized(
                totalExpensesRecognized != null
                        ? totalExpensesRecognized.setScale(2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
        );
        resp.setTotalUnpaidBalance(
                totalUnpaidBalance != null
                        ? totalUnpaidBalance.setScale(2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
        );
        resp.setCreatedAt(vendor.getCreatedAt());
        resp.setCreatedBy(vendor.getCreatedBy());
        resp.setUpdatedAt(vendor.getUpdatedAt());
        resp.setUpdatedBy(vendor.getUpdatedBy());
        return resp;
    }

    public OperatingExpenseResponse toExpenseResponse(
            OperatingExpense expense,
            String vendorName,
            String expenseAccountCode,
            String creditAccountCode,
            String journalEntryNumber
    ) {
        OperatingExpenseResponse resp = new OperatingExpenseResponse();
        resp.setId(expense.getId());
        resp.setPropertyId(expense.getPropertyId());
        resp.setVendorId(expense.getVendorId());
        resp.setVendorName(vendorName);
        resp.setExpenseNumber(expense.getExpenseNumber());
        resp.setExpenseCategory(expense.getExpenseCategory());
        resp.setPaymentType(expense.getPaymentType());
        resp.setSettlementStatus(expense.getSettlementStatus());
        resp.setDescription(expense.getDescription());
        resp.setVendorInvoiceNumber(expense.getVendorInvoiceNumber());
        resp.setEvidenceReference(expense.getEvidenceReference());
        resp.setExpenseDate(expense.getExpenseDate());
        resp.setAccountingDate(expense.getAccountingDate());
        resp.setAmount(expense.getAmount());
        resp.setCurrency(expense.getCurrency());
        resp.setStatus(expense.getStatus());
        resp.setClassificationDecision(expense.getClassificationDecision());
        resp.setClassificationRationale(expense.getClassificationRationale());
        resp.setClassifiedBy(expense.getClassifiedBy());
        resp.setExpenseAccountId(expense.getExpenseAccountId());
        resp.setExpenseAccountCode(expenseAccountCode);
        resp.setCreditAccountId(expense.getCreditAccountId());
        resp.setCreditAccountCode(creditAccountCode);
        resp.setJournalEntryId(expense.getJournalEntryId());
        resp.setJournalEntryNumber(journalEntryNumber);
        resp.setIdempotencyKey(expense.getIdempotencyKey());
        resp.setPostedAt(expense.getPostedAt());
        resp.setCreatedAt(expense.getCreatedAt());
        resp.setCreatedBy(expense.getCreatedBy());
        return resp;
    }
}
