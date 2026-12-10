package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.entity.PublicBookingHold;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.PublicBookingHoldRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PublicBookingCheckoutCancellationServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RoomTypeRepository roomTypes = mock(RoomTypeRepository.class);
    private final PublicBookingHoldRepository holds = mock(PublicBookingHoldRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);
    private final PublicBookingQuoteSigner signer = new PublicBookingQuoteSigner(
            "dev-only-cancel-test-signing-key-more-than-32-bytes"
                    .getBytes(StandardCharsets.UTF_8), clock);
    private final PublicBookingCheckoutCancellationService service =
            new PublicBookingCheckoutCancellationService(jdbc, roomTypes, holds, signer);

    @Test
    void invalidKeyFailsBeforeAnyDatabaseLookup() {
        assertThatThrownBy(() -> service.cancel(UUID.randomUUID(),
                "short", "anything")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc, roomTypes, holds);
    }

    @Test
    void tamperedQuoteFailsBeforeAnyDatabaseLookup() {
        assertThatThrownBy(() -> service.cancel(UUID.randomUUID(),
                "valid-key-for-this-test-2026", "forged.quote"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc, roomTypes, holds);
    }

    @Test
    void foreignRoomTypeIsRejectedBeforeLoadingCheckout() {
        UUID property = UUID.randomUUID();
        UUID room = UUID.randomUUID();
        var q = new PublicBookingQuoteSigner.Quote(
                UUID.randomUUID(), property, room,
                java.time.LocalDate.of(2027,1,3), java.time.LocalDate.of(2027,1,4),
                1, 2, "ROOM_ONLY", PublicBookingPaymentAmounts.Selection.FULL,
                new java.math.BigDecimal("1000.00"), new java.math.BigDecimal("1000.00"),
                java.math.BigDecimal.ZERO, clock.instant().plusSeconds(600));
        RoomType foreign = new RoomType();
        foreign.setPropertyId(UUID.randomUUID());
        when(roomTypes.findByIdForUpdate(room)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(() -> service.cancel(property,
                "valid-key-for-this-test-2026", signer.sign(q)))
                .isInstanceOf(BusinessValidationException.class);
        verifyNoInteractions(jdbc, holds);
    }
}
