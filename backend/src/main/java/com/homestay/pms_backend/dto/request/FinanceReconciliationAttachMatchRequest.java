package com.homestay.pms_backend.dto.request;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public class FinanceReconciliationAttachMatchRequest {

    @NotNull(message = "matchId is required")
    private UUID matchId;

    public UUID getMatchId() { return matchId; }
    public void setMatchId(UUID matchId) { this.matchId = matchId; }
}
