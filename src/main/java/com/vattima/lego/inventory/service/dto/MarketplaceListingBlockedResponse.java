package com.vattima.lego.inventory.service.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** The 400 body of a refused marketplace listing action: what was refused, and one entry per blocker. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MarketplaceListingBlockedResponse {
    private String message;
    private List<MarketplaceListingReadinessIssue> blockers;
}
