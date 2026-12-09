package com.vattima.lego.inventory.service.api;

import com.vattima.lego.inventory.service.dto.WoodenToyBricklinkPairRequest;
import io.legohunter.data.dto.LegoWoodenToyBricklinkCandidate;
import io.legohunter.data.dto.LegoWoodenToyBricklinkPair;

import java.util.List;

/**
 * Which BrickLink catalog item a wooden toys catalog entry is: the pairs the owner has confirmed, and the
 * BrickLink items offered for an entry.
 *
 * <p>A pair is a statement about the two catalogs. Nothing here links an owned item: that stays the
 * owner's choice at intake.
 */
public interface WoodenToyBricklinkPairService {
    /** Every confirmed pair. */
    List<LegoWoodenToyBricklinkPair> findPairs();

    /** Confirms a pair. Both sides must exist, BrickLink must still list its item, and the pair must be new. */
    LegoWoodenToyBricklinkPair confirmPair(WoodenToyBricklinkPairRequest request);

    void removePair(Integer pairId);

    /** The BrickLink items offered for an entry: confirmed pairs first, then what the number rule suggests. */
    List<LegoWoodenToyBricklinkCandidate> findCandidates(Integer woodenToyCatalogItemId);
}
