package com.vattima.lego.inventory.service.controller;

import com.vattima.lego.inventory.service.api.WoodenToyBricklinkPairService;
import com.vattima.lego.inventory.service.dto.WoodenToyBricklinkPairRequest;
import com.vattima.lego.inventory.service.logging.LogExecution;
import io.legohunter.data.dto.LegoWoodenToyBricklinkCandidate;
import io.legohunter.data.dto.LegoWoodenToyBricklinkPair;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Which BrickLink catalog item a wooden toys catalog entry is.
 *
 * <p>The owner confirms a pair once; it is then offered whenever the entry is looked up. Where nothing is
 * confirmed, a number rule suggests an item. A candidate is an offer: no owned item is linked from it.
 */
@RestController
@RequestMapping("/api/v1/items/lego-wooden-toys")
@RequiredArgsConstructor
public class WoodenToyBricklinkPairController {
    private final WoodenToyBricklinkPairService woodenToyBricklinkPairService;

    /** Every confirmed pair. */
    @GetMapping("/bricklink-pairs")
    @LogExecution
    public ResponseEntity<List<LegoWoodenToyBricklinkPair>> findPairs() {
        return ResponseEntity.ok(woodenToyBricklinkPairService.findPairs());
    }

    /** Confirms a pair: 201 with the pair. A pair that exists, or an item BrickLink no longer lists, is a 409. */
    @PostMapping("/bricklink-pairs")
    @LogExecution
    public ResponseEntity<LegoWoodenToyBricklinkPair> confirmPair(@Valid @RequestBody WoodenToyBricklinkPairRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(woodenToyBricklinkPairService.confirmPair(request));
    }

    /** Removes a pair: 204. Owned items linked to either side keep their links. */
    @DeleteMapping("/bricklink-pairs/{pairId}")
    @LogExecution
    public ResponseEntity<Void> removePair(@PathVariable Integer pairId) {
        woodenToyBricklinkPairService.removePair(pairId);
        return ResponseEntity.noContent().build();
    }

    /** The BrickLink items offered for an entry: confirmed pairs first, then what the number rule suggests. */
    @GetMapping("/{externalCatalogItemId}/bricklink-candidates")
    @LogExecution
    public ResponseEntity<List<LegoWoodenToyBricklinkCandidate>> findCandidates(@PathVariable Integer externalCatalogItemId) {
        return ResponseEntity.ok(woodenToyBricklinkPairService.findCandidates(externalCatalogItemId));
    }
}
