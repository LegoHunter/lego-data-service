package com.vattima.lego.inventory.service.exception;

import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessIssue;

import java.util.List;

/**
 * A marketplace listing action (create a draft, change a draft, queue a lot request) that was refused.
 * It carries every blocker that stood in the way, in the same shape the readiness and preview responses
 * report them, and is answered as 400 with that list. Nothing was written.
 */
public class MarketplaceListingBlockedException extends LegoDataServiceException {
    private final transient List<MarketplaceListingReadinessIssue> blockers;

    public MarketplaceListingBlockedException(String message, List<MarketplaceListingReadinessIssue> blockers) {
        super(message);
        this.blockers = List.copyOf(blockers);
    }

    public List<MarketplaceListingReadinessIssue> getBlockers() {
        return blockers;
    }
}
