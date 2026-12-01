package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.OwnerCapitalContributionRequest;
import com.homestay.pms_backend.dto.request.PropertyOwnerCreateRequest;
import com.homestay.pms_backend.dto.response.OwnerCapitalContributionResponse;
import com.homestay.pms_backend.dto.response.PropertyOwnerResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.OwnerContributionMethod;
import com.homestay.pms_backend.enums.OwnerContributionStatus;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.service.OwnerCapitalService;
import com.homestay.pms_backend.test.IsolatedDatabaseTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@IsolatedDatabaseTest
@DisplayName("Step 3.4.3.13B.7B: V19 Owner Capital Contributions Integration Tests")
class OwnerCapitalIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private OwnerCapitalService ownerCapitalService;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private JdbcTemplate appJdbcTemplate;

    private Property propertyA;
    private Property propertyB;
    private LocalDate today;
    private final List<UUID> createdPropertyIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        propertyA = createProperty("La Vivante Homestay " + UUID.randomUUID().toString().substring(0, 6), "LV-" + UUID.randomUUID().toString().substring(0, 6));
        propertyB = createProperty("El Hogar Heritage " + UUID.randomUUID().toString().substring(0, 6), "EH-" + UUID.randomUUID().toString().substring(0, 6));

        initializePropertyFinances(propertyA.getId());
        initializePropertyFinances(propertyB.getId());

        setupSecurityContext(UUID.randomUUID(), "owner-admin@lavivante.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        JdbcTemplate admin = createAdminJdbcTemplate();
        admin.execute("TRUNCATE TABLE owner_capital_contributions, property_owners CASCADE");
        admin.execute("TRUNCATE TABLE api_idempotency_keys CASCADE");
        admin.execute("TRUNCATE TABLE finance_audit_events, finance_journal_lines, finance_journal_entries CASCADE");
        admin.execute("TRUNCATE TABLE finance_accounting_periods, finance_accounts, property_financial_settings CASCADE");
        for (UUID propId : createdPropertyIds) {
            try {
                admin.update("DELETE FROM properties WHERE id = ?", propId);
            } catch (Exception ignored) {
            }
        }
        createdPropertyIds.clear();
    }

    @Test
    @DisplayName("A & B. Owner registration and multiple owners in one property")
    void testAB_OwnerRegistrationAndMultipleOwners() {
        PropertyOwnerResponse owner1 = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        PropertyOwnerResponse owner2 = registerOwnerFixture(propertyA.getId(), "Meera Kapoor");

        assertThat(owner1.getId()).isNotNull();
        assertThat(owner1.getPropertyId()).isEqualTo(propertyA.getId());
        assertThat(owner1.isActive()).isTrue();
        assertThat(owner1.getTotalCapitalContributed()).isEqualByComparingTo("0.00");

        List<PropertyOwnerResponse> owners = ownerCapitalService.getOwnersForProperty(propertyA.getId());
        assertThat(owners).hasSize(2);
        assertThat(owners).extracting(PropertyOwnerResponse::getOwnerName)
                .containsExactly("Aarav Sharma", "Meera Kapoor");
    }

    @Test
    @DisplayName("B2. Same-name owners distinguished by UUID; contact update & deactivation preserve posted history")
    void testB2_SameNameOwnersAndContactUpdate() {
        PropertyOwnerResponse namesake1 = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        PropertyOwnerResponse namesake2 = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        assertThat(namesake1.getId()).isNotEqualTo(namesake2.getId());

        OwnerCapitalContributionResponse c1 = ownerCapitalService.recordContribution(
                propertyA.getId(), "KEY-NAME-1", cashContributionRequest(namesake1.getId(), "10000.00")
        );
        OwnerCapitalContributionResponse c2 = ownerCapitalService.recordContribution(
                propertyA.getId(), "KEY-NAME-2", cashContributionRequest(namesake2.getId(), "25000.00")
        );

        assertThat(c1.getOwnerId()).isEqualTo(namesake1.getId());
        assertThat(c2.getOwnerId()).isEqualTo(namesake2.getId());

        // Safe contact update & deactivation on namesake1 preserves posted history
        createAdminJdbcTemplate().update(
                "UPDATE property_owners SET contact_phone = '+919900112233', is_active = FALSE WHERE id = ?",
                namesake1.getId()
        );

        List<OwnerCapitalContributionResponse> history =
                ownerCapitalService.getContributionsForProperty(propertyA.getId(), namesake1.getId());
        assertThat(history).hasSize(1);
        assertThat(history.get(0).getAmount()).isEqualByComparingTo("10000.00");
    }

    @Test
    @DisplayName("C. Cross-property owner rejected")
    void testC_CrossPropertyOwnerRejected() {
        PropertyOwnerResponse ownerB = registerOwnerFixture(propertyB.getId(), "Owner B");
        OwnerCapitalContributionRequest req = cashContributionRequest(ownerB.getId(), "10000.00");

        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-C", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not belong to the target property");
    }

    @Test
    @DisplayName("D & L & N. Cash contribution debits 1010 and credits 3010 with PHYSICAL_CASH_ACKNOWLEDGED")
    void testDLN_CashContribution() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        OwnerCapitalContributionRequest req = cashContributionRequest(owner.getId(), "75000.00");

        OwnerCapitalContributionResponse resp = ownerCapitalService.recordContribution(propertyA.getId(), "KEY-CASH-D", req);

        assertThat(resp.getStatus()).isEqualTo(OwnerContributionStatus.POSTED);
        assertThat(resp.getContributionMethod()).isEqualTo(OwnerContributionMethod.CASH_CONTRIBUTION);
        assertThat(resp.getVerificationMode()).isEqualTo(PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED);
        assertThat(resp.getDebitAccountCode()).isEqualTo("1010");
        assertThat(resp.getCreditAccountCode()).isEqualTo("3010");
        assertThat(resp.getAmount()).isEqualByComparingTo("75000.00");

        assertJournalLines(resp.getJournalEntryId(), "1010", "3010", "75000.00");
    }

    @Test
    @DisplayName("E & M & N. Verified bank contribution debits 1020 and credits 3010 with MANUAL_STAFF_ATTESTATION")
    void testEMN_VerifiedBankContribution() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        OwnerCapitalContributionRequest req = bankContributionRequest(owner.getId(), "500000.00", "NEFT-HDFC-998877");

        OwnerCapitalContributionResponse resp = ownerCapitalService.recordContribution(propertyA.getId(), "KEY-BANK-E", req);

        assertThat(resp.getStatus()).isEqualTo(OwnerContributionStatus.POSTED);
        assertThat(resp.getContributionMethod()).isEqualTo(OwnerContributionMethod.BANK_CONTRIBUTION);
        assertThat(resp.getVerificationMode()).isEqualTo(PaymentVerificationMode.MANUAL_STAFF_ATTESTATION);
        assertThat(resp.getExternalReference()).isEqualTo("NEFT-HDFC-998877");
        assertThat(resp.getDebitAccountCode()).isEqualTo("1020");
        assertThat(resp.getCreditAccountCode()).isEqualTo("3010");
        assertThat(resp.getAmount()).isEqualByComparingTo("500000.00");

        assertJournalLines(resp.getJournalEntryId(), "1020", "3010", "500000.00");
    }

    @Test
    @DisplayName("E2. Duplicate bank external reference with different idempotency key rejected within same property")
    void testE2_DuplicateBankReferenceRejected() {
        PropertyOwnerResponse ownerA = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        PropertyOwnerResponse ownerB = registerOwnerFixture(propertyB.getId(), "El Hogar Owner");

        ownerCapitalService.recordContribution(
                propertyA.getId(), "KEY-BANK-DUP-1", bankContributionRequest(ownerA.getId(), "100000.00", "NEFT-DUP-999")
        );

        // Same property, different idempotency key, same external reference (with whitespace/case variation) -> rejected
        OwnerCapitalContributionRequest dupRefReq = bankContributionRequest(ownerA.getId(), "100000.00", " neft-dup-999 ");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-BANK-DUP-2", dupRefReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("already exists for this property");

        // Different property with its own reference -> allowed
        OwnerCapitalContributionResponse propBResp = ownerCapitalService.recordContribution(
                propertyB.getId(), "KEY-BANK-B-1", bankContributionRequest(ownerB.getId(), "100000.00", "NEFT-DUP-999")
        );
        assertThat(propBResp.getStatus()).isEqualTo(OwnerContributionStatus.POSTED);
    }

    @Test
    @DisplayName("F. Unverified bank contribution rejected")
    void testF_UnverifiedBankContributionRejected() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");

        OwnerCapitalContributionRequest unverified = bankContributionRequest(owner.getId(), "100000.00", "UTR-123");
        unverified.setBankCreditVerified(false);
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-F1", unverified))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Manual bank-credit verification confirmation is required");

        OwnerCapitalContributionRequest noRef = bankContributionRequest(owner.getId(), "100000.00", " ");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-F2", noRef))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("External bank transaction reference");

        OwnerCapitalContributionRequest noNotes = bankContributionRequest(owner.getId(), "100000.00", "UTR-123");
        noNotes.setVerificationNotes(" ");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-F3", noNotes))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Manual bank-credit verification evidence notes are required");
    }

    @Test
    @DisplayName("G. Inactive owner rejected")
    void testG_InactiveOwnerRejected() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Inactive Owner");
        createAdminJdbcTemplate().update("UPDATE property_owners SET is_active = FALSE WHERE id = ?", owner.getId());

        OwnerCapitalContributionRequest req = cashContributionRequest(owner.getId(), "5000.00");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-G", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("inactive owner");
    }

    @Test
    @DisplayName("H. Negative, zero, and unsupported currency rejected")
    void testH_InvalidAmountAndCurrencyRejected() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");

        OwnerCapitalContributionRequest zero = cashContributionRequest(owner.getId(), "0.00");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-H1", zero))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("strictly greater than 0.00");

        OwnerCapitalContributionRequest neg = cashContributionRequest(owner.getId(), "-500.00");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-H2", neg))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("strictly greater than 0.00");

        OwnerCapitalContributionRequest usd = cashContributionRequest(owner.getId(), "500.00");
        usd.setCurrency("USD");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-H3", usd))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Only INR is supported");
    }

    @Test
    @DisplayName("I. Future date and unauthorized backdating rejected")
    void testI_FutureAndBackdatedContributionsRejected() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");

        OwnerCapitalContributionRequest future = cashContributionRequest(owner.getId(), "10000.00");
        future.setAccountingDate(today.plusDays(1));
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-I1", future))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Future-dated");

        OwnerCapitalContributionRequest backdated = cashContributionRequest(owner.getId(), "10000.00");
        backdated.setAccountingDate(today.minusDays(1));
        backdated.setTransactionDate(today.minusDays(1));
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-I2", backdated))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("cannot backdate");
    }

    @Test
    @DisplayName("J. Closed accounting period blocks contribution")
    void testJ_ClosedAccountingPeriodRejected() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");

        createAdminJdbcTemplate().update(
                "UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP, closed_by = 'admin' WHERE property_id = ?",
                propertyA.getId()
        );

        OwnerCapitalContributionRequest req = bankContributionRequest(owner.getId(), "50000.00", "UTR-CLOSED");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-J", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No OPEN accounting period");
    }

    @Test
    @DisplayName("K. Locked accounting date blocks contribution")
    void testK_LockedAccountingDateRejected() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");

        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?",
                Date.valueOf(today), propertyA.getId()
        );

        OwnerCapitalContributionRequest req = bankContributionRequest(owner.getId(), "50000.00", "UTR-LOCKED");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-K", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("locked accounting period");
    }

    @Test
    @DisplayName("O. No impact on guest revenue (4000), guest AR (1100), guest advances (2100), or expenses (5xxx)")
    void testO_NoGuestRevenueOrExpenseImpact() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        ownerCapitalService.recordContribution(propertyA.getId(), "KEY-O1", bankContributionRequest(owner.getId(), "500000.00", "UTR-O1"));

        BigDecimal nonCapitalAccountsActivity = appJdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.debit_amount + jl.credit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE jl.property_id = ?
                  AND a.account_code IN ('1100', '2100', '4000', '5000', '5100', '5200', '5300')
                """, BigDecimal.class, propertyA.getId());

        assertThat(nonCapitalAccountsActivity).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("P & Q. Duplicate idempotency request and multi-staff replay")
    void testPQ_DuplicateAndMultiStaffReplay() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        OwnerCapitalContributionRequest req = bankContributionRequest(owner.getId(), "200000.00", "UTR-PQ-1");

        IdempotentResult<OwnerCapitalContributionResponse> first =
                ownerCapitalService.recordContributionIdempotent(propertyA.getId(), "KEY-PQ", req);
        assertThat(first.replayed()).isFalse();

        // Different authorized staff retries same idempotency key
        setupSecurityContext(UUID.randomUUID(), "second-admin@lavivante.com");
        IdempotentResult<OwnerCapitalContributionResponse> second =
                ownerCapitalService.recordContributionIdempotent(propertyA.getId(), "KEY-PQ", req);

        assertThat(second.replayed()).isTrue();
        assertThat(second.data().getId()).isEqualTo(first.data().getId());
        assertThat(second.data().getJournalEntryId()).isEqualTo(first.data().getJournalEntryId());
    }

    @Test
    @DisplayName("R. Changed payload with same idempotency key rejected with conflict")
    void testR_ChangedPayloadConflict() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        ownerCapitalService.recordContribution(propertyA.getId(), "KEY-R", bankContributionRequest(owner.getId(), "100000.00", "UTR-R1"));

        OwnerCapitalContributionRequest modified = bankContributionRequest(owner.getId(), "150000.00", "UTR-R1");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-R", modified))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    @DisplayName("S. Replay survives V13 HTTP idempotency table cleanup")
    void testS_ReplayAfterHttpIdempotencyCleanup() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        OwnerCapitalContributionRequest req = bankContributionRequest(owner.getId(), "300000.00", "UTR-S1");

        IdempotentResult<OwnerCapitalContributionResponse> first =
                ownerCapitalService.recordContributionIdempotent(propertyA.getId(), "KEY-S", req);

        createAdminJdbcTemplate().update("DELETE FROM api_idempotency_keys WHERE idempotency_key = 'KEY-S'");

        IdempotentResult<OwnerCapitalContributionResponse> replayed =
                ownerCapitalService.recordContributionIdempotent(propertyA.getId(), "KEY-S", req);
        assertThat(replayed.replayed()).isTrue();
        assertThat(replayed.data().getId()).isEqualTo(first.data().getId());
    }

    @Test
    @DisplayName("T. Concurrent duplicate submissions and simultaneous contributions from different owners")
    void testT_ConcurrentSubmissionsAndMultiOwner() throws Exception {
        PropertyOwnerResponse owner1 = registerOwnerFixture(propertyA.getId(), "Owner One");
        PropertyOwnerResponse owner2 = registerOwnerFixture(propertyA.getId(), "Owner Two");

        // 1. Six simultaneous identical requests produce strictly one contribution and one journal
        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<OwnerCapitalContributionResponse> results = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        OwnerCapitalContributionRequest dupReq = bankContributionRequest(owner1.getId(), "100000.00", "UTR-CONC-DUP");
        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
                    results.add(ownerCapitalService.recordContribution(propertyA.getId(), "KEY-CONC-DUP", dupReq));
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    done.countDown();
                }
            });
        }
        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        done.await(15, TimeUnit.SECONDS);

        Integer dupCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM owner_capital_contributions WHERE property_id = ? AND idempotency_key = 'KEY-CONC-DUP'",
                Integer.class, propertyA.getId()
        );
        Integer jeDupCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ? AND idempotency_key = 'KEY-CONC-DUP'",
                Integer.class, propertyA.getId()
        );
        assertThat(dupCount).isEqualTo(1);
        assertThat(jeDupCount).isEqualTo(1);
        assertThat(results.size() + errors.size()).isEqualTo(6);

        // 2. Simultaneous contributions from different owners
        CountDownLatch ready2 = new CountDownLatch(2);
        CountDownLatch start2 = new CountDownLatch(1);
        CountDownLatch done2 = new CountDownLatch(2);
        List<Throwable> multiErrors = Collections.synchronizedList(new ArrayList<>());

        UUID[] owners = new UUID[]{owner1.getId(), owner2.getId()};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            executor.submit(() -> {
                ready2.countDown();
                try {
                    start2.await();
                    setupSecurityContext(UUID.randomUUID(), "admin" + idx + "@lavivante.com");
                    ownerCapitalService.recordContribution(
                            propertyA.getId(),
                            "KEY-MULTI-" + idx,
                            cashContributionRequest(owners[idx], "25000.00")
                    );
                } catch (Throwable t) {
                    multiErrors.add(t);
                } finally {
                    done2.countDown();
                }
            });
        }
        ready2.await(5, TimeUnit.SECONDS);
        start2.countDown();
        done2.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(multiErrors).isEmpty();
    }

    @Test
    @DisplayName("U. Journal rollback leaves zero partial contribution or journal rows on failure")
    void testU_FullRollbackOnFailure() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");

        // Disable account 3010 posting to force failure inside fn_post_journal_entry after draft insert
        createAdminJdbcTemplate().update(
                "UPDATE finance_accounts SET is_active = FALSE WHERE property_id = ? AND account_code = '3010'",
                propertyA.getId()
        );

        OwnerCapitalContributionRequest req = bankContributionRequest(owner.getId(), "100000.00", "UTR-ROLLBACK");
        assertThatThrownBy(() -> ownerCapitalService.recordContribution(propertyA.getId(), "KEY-U", req))
                .isInstanceOf(BusinessValidationException.class);

        Integer contribCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM owner_capital_contributions WHERE property_id = ?", Integer.class, propertyA.getId()
        );
        Integer jeCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?", Integer.class, propertyA.getId()
        );
        assertThat(contribCount).isZero();
        assertThat(jeCount).isZero();
    }

    @Test
    @DisplayName("V & W. Database immutability and no hard delete for contributions and owners with posted records")
    void testVW_DatabaseImmutabilityAndNoDelete() {
        PropertyOwnerResponse owner = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        OwnerCapitalContributionResponse resp = ownerCapitalService.recordContribution(
                propertyA.getId(), "KEY-VW", bankContributionRequest(owner.getId(), "100000.00", "UTR-VW")
        );

        JdbcTemplate admin = createAdminJdbcTemplate();

        assertThatThrownBy(() -> admin.update(
                "UPDATE owner_capital_contributions SET amount = 999.00 WHERE id = ?", resp.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> admin.update(
                "DELETE FROM owner_capital_contributions WHERE id = ?", resp.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> admin.update(
                "UPDATE property_owners SET owner_name = 'Altered Name' WHERE id = ?", owner.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> admin.update(
                "DELETE FROM property_owners WHERE id = ?", owner.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> admin.update(
                "UPDATE property_owners SET property_id = ? WHERE id = ?", propertyB.getId(), owner.getId()
        )).isInstanceOf(DataAccessException.class);

        // Fabricated POSTED contribution referencing a DRAFT journal entry must be blocked by trigger
        UUID draftJeId = UUID.randomUUID();
        admin.update("""
                INSERT INTO finance_journal_entries (
                    id, property_id, accounting_period_id, entry_number, transaction_date,
                    accounting_date, entry_type, status, currency, description, reference,
                    source_type, source_id, idempotency_key, total_amount, created_by
                ) VALUES (
                    ?, ?, (SELECT id FROM finance_accounting_periods WHERE property_id = ? LIMIT 1),
                    'JE-DRAFT-VW', CURRENT_DATE, CURRENT_DATE, 'STANDARD', 'DRAFT', 'INR',
                    'Draft JE', 'REF', 'OWNER_CAPITAL_CONTRIBUTION', gen_random_uuid(), 'IDEM-DRAFT-VW', 0.00, 'test'
                )
                """, draftJeId, propertyA.getId(), propertyA.getId());

        assertThatThrownBy(() -> admin.update("""
                INSERT INTO owner_capital_contributions (
                    id, property_id, owner_id, contribution_number, contribution_method,
                    amount, currency, transaction_date, accounting_date, status, verification_mode,
                    external_reference, verified_at, verified_by, verification_notes,
                    debit_account_id, credit_account_id, journal_entry_id,
                    idempotency_key, request_fingerprint, created_by
                ) VALUES (
                    gen_random_uuid(), ?, ?, 'CAP-FAB-1', 'CASH_CONTRIBUTION',
                    1000.00, 'INR', CURRENT_DATE, CURRENT_DATE, 'POSTED', 'PHYSICAL_CASH_ACKNOWLEDGED',
                    'CASH', CURRENT_TIMESTAMP, 'test', 'notes',
                    ?, ?, ?, 'IDEM-FAB', 'FP-FAB', 'test'
                )
                """, propertyA.getId(), owner.getId(), resp.getDebitAccountId(), resp.getCreditAccountId(), draftJeId))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    @DisplayName("X & Y. Property isolation and separate owner vs property totals")
    void testXY_PropertyIsolationAndSeparateTotals() {
        PropertyOwnerResponse ownerA1 = registerOwnerFixture(propertyA.getId(), "Aarav Sharma");
        PropertyOwnerResponse ownerA2 = registerOwnerFixture(propertyA.getId(), "Meera Kapoor");
        PropertyOwnerResponse ownerB1 = registerOwnerFixture(propertyB.getId(), "El Hogar Owner");

        ownerCapitalService.recordContribution(propertyA.getId(), "KEY-XY-1", bankContributionRequest(ownerA1.getId(), "500000.00", "UTR-A1"));
        ownerCapitalService.recordContribution(propertyA.getId(), "KEY-XY-2", cashContributionRequest(ownerA2.getId(), "100000.00"));
        ownerCapitalService.recordContribution(propertyB.getId(), "KEY-XY-3", bankContributionRequest(ownerB1.getId(), "250000.00", "UTR-B1"));

        List<PropertyOwnerResponse> ownersA = ownerCapitalService.getOwnersForProperty(propertyA.getId());
        assertThat(ownersA).hasSize(2);
        assertThat(ownersA).filteredOn(o -> o.getId().equals(ownerA1.getId())).first()
                .extracting(PropertyOwnerResponse::getTotalCapitalContributed)
                .satisfies(v -> assertThat(v).isEqualByComparingTo("500000.00"));
        assertThat(ownersA).filteredOn(o -> o.getId().equals(ownerA2.getId())).first()
                .extracting(PropertyOwnerResponse::getTotalCapitalContributed)
                .satisfies(v -> assertThat(v).isEqualByComparingTo("100000.00"));

        BigDecimal glCapitalA = appJdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.credit_amount - jl.debit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON jl.journal_entry_id = je.id
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE jl.property_id = ? AND je.status = 'POSTED' AND a.account_code = '3010'
                """, BigDecimal.class, propertyA.getId());
        assertThat(glCapitalA).isEqualByComparingTo("600000.00");

        BigDecimal glCapitalB = appJdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.credit_amount - jl.debit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON jl.journal_entry_id = je.id
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE jl.property_id = ? AND je.status = 'POSTED' AND a.account_code = '3010'
                """, BigDecimal.class, propertyB.getId());
        assertThat(glCapitalB).isEqualByComparingTo("250000.00");
    }

    private PropertyOwnerResponse registerOwnerFixture(UUID propId, String name) {
        PropertyOwnerCreateRequest req = new PropertyOwnerCreateRequest();
        req.setOwnerName(name);
        req.setContactEmail(name.toLowerCase().replace(" ", ".") + "@example.com");
        return ownerCapitalService.registerOwner(propId, req);
    }

    private OwnerCapitalContributionRequest cashContributionRequest(UUID ownerId, String amount) {
        OwnerCapitalContributionRequest req = new OwnerCapitalContributionRequest();
        req.setOwnerId(ownerId);
        req.setContributionMethod(OwnerContributionMethod.CASH_CONTRIBUTION);
        req.setAmount(new BigDecimal(amount));
        req.setCurrency("INR");
        req.setCashReceivedAcknowledged(true);
        req.setVerificationNotes("Physical cash counted and placed in property safe");
        return req;
    }

    private OwnerCapitalContributionRequest bankContributionRequest(UUID ownerId, String amount, String externalRef) {
        OwnerCapitalContributionRequest req = new OwnerCapitalContributionRequest();
        req.setOwnerId(ownerId);
        req.setContributionMethod(OwnerContributionMethod.BANK_CONTRIBUTION);
        req.setAmount(new BigDecimal(amount));
        req.setCurrency("INR");
        req.setExternalReference(externalRef);
        req.setBankCreditVerified(true);
        req.setVerificationNotes("Confirmed bank credit on property statement");
        return req;
    }

    private void assertJournalLines(UUID journalEntryId, String expectedDebitCode, String expectedCreditCode, String expectedAmount) {
        List<Map<String, Object>> lines = appJdbcTemplate.queryForList("""
                SELECT a.account_code, jl.debit_amount, jl.credit_amount
                FROM finance_journal_lines jl
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE jl.journal_entry_id = ?
                ORDER BY jl.line_number ASC
                """, journalEntryId);

        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).get("account_code")).isEqualTo(expectedDebitCode);
        assertThat((BigDecimal) lines.get(0).get("debit_amount")).isEqualByComparingTo(expectedAmount);
        assertThat((BigDecimal) lines.get(0).get("credit_amount")).isEqualByComparingTo("0.00");

        assertThat(lines.get(1).get("account_code")).isEqualTo(expectedCreditCode);
        assertThat((BigDecimal) lines.get(1).get("debit_amount")).isEqualByComparingTo("0.00");
        assertThat((BigDecimal) lines.get(1).get("credit_amount")).isEqualByComparingTo(expectedAmount);
    }

    private Property createProperty(String name, String code) {
        Property p = new Property();
        p.setName(name);
        p.setCode(code);
        p.setAddressLine1("Mall Road");
        p.setCity("Nainital");
        p.setState("Uttarakhand");
        p.setCountry("India");
        p.setTimezone("Asia/Kolkata");
        p.setActive(true);
        p = propertyRepository.saveAndFlush(p);
        createdPropertyIds.add(p.getId());
        return p;
    }

    private void initializePropertyFinances(UUID propertyId) {
        LocalDate monthStart = today.withDayOfMonth(1);
        createAdminJdbcTemplate().execute(
                "SELECT fn_initialize_property_finances('" + propertyId + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + monthStart + "'::DATE)"
        );
    }

    private void setupSecurityContext(UUID staffId, String email) {
        AuthenticatedStaffPrincipal principal = new AuthenticatedStaffPrincipal(staffId, email, "Owner", "Admin");
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        SecurityContextHolder.setContext(context);
    }

    private JdbcTemplate createAdminJdbcTemplate() {
        DriverManagerDataSource adminDs = new DriverManagerDataSource();
        adminDs.setDriverClassName("org.postgresql.Driver");
        adminDs.setUrl(environment.getProperty("TEST_FLYWAY_URL", "jdbc:postgresql://localhost:5433/v7_disposable_db"));
        adminDs.setUsername(environment.getProperty("TEST_FLYWAY_USER", "pms_admin"));
        adminDs.setPassword(environment.getProperty("TEST_FLYWAY_PASSWORD", "disposable_pass"));
        return new JdbcTemplate(adminDs);
    }
}
