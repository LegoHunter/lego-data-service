package com.vattima.lego.inventory.service.controller;

import com.vattima.lego.inventory.service.api.ItemInventoryService;
import com.vattima.lego.inventory.service.api.MarketplaceListingService;
import com.vattima.lego.inventory.service.dto.CatalogLinkReplacementRequest;
import com.vattima.lego.inventory.service.dto.AddItemInventoryRequest;
import com.vattima.lego.inventory.service.dto.AddItemInventoryResponse;
import com.vattima.lego.inventory.service.dto.InventoryDetailsUpdateRequest;
import com.vattima.lego.inventory.service.dto.InventorySearchResponse;
import com.vattima.lego.inventory.service.dto.InventoryStateUpdateRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingDraftResponse;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessResponse;
import com.vattima.lego.inventory.service.dto.SaleIntentUpdateRequest;
import com.vattima.lego.inventory.service.logging.LogExecution;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import io.legohunter.data.dao.ItemInventoryDao;
import io.legohunter.data.dto.ItemInventory;
import io.legohunter.data.dto.ItemInventorySeedSource;
import io.legohunter.data.dto.ItemInventorySearchCriteria;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/inventory")
@RequiredArgsConstructor
@Validated
public class ItemInventoryController {

    private final ItemInventoryService itemInventoryService;
    private final MarketplaceListingService marketplaceListingService;
    private final ItemInventoryDao itemInventoryDao;

    @GetMapping
    @LogExecution
    public ResponseEntity<Set<ItemInventory>> findAll() {
        return ResponseEntity.ok(itemInventoryDao.findAll());
    }

    @PostMapping("/search")
    @LogExecution
    public ResponseEntity<InventorySearchResponse> search(@RequestBody(required = false) ItemInventorySearchCriteria criteria) {
        return ResponseEntity.ok(itemInventoryService.searchInventory(criteria));
    }

    @GetMapping("/uuid/{uuid}")
    @LogExecution
    public ResponseEntity<ItemInventory> findByUuid(@PathVariable final String uuid) {
        return itemInventoryDao.findByUuid(uuid).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{itemInventoryId}")
    @LogExecution
    public ResponseEntity<ItemInventory> findByUuid(@PathVariable final Integer itemInventoryId) {
        return itemInventoryDao.findByItemInventoryId(itemInventoryId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{itemInventoryId}/marketplace-listings")
    @LogExecution
    public ResponseEntity<Set<MarketplaceListingDraftResponse>> findMarketplaceListings(
            @PathVariable final Integer itemInventoryId
    ) {
        return ResponseEntity.ok(marketplaceListingService.findByItemInventoryId(itemInventoryId));
    }

    @GetMapping("/{itemInventoryId}/marketplace-readiness")
    @LogExecution
    public ResponseEntity<MarketplaceListingReadinessResponse> evaluateMarketplaceReadiness(
            @PathVariable final Integer itemInventoryId,
            @RequestParam(required = false) String marketplaceCode
    ) {
        return ResponseEntity.ok(marketplaceListingService.evaluateReadiness(itemInventoryId, marketplaceCode));
    }

    @GetMapping("/seed-sources")
    public ResponseEntity<List<ItemInventorySeedSource>> findSeedSources(
            @RequestParam(required = false) String sourceSystem,
            @RequestParam(required = false) String seedRunId) {
        return ResponseEntity.ok(itemInventoryService.findSeedSources(sourceSystem, seedRunId));
    }

    @PostMapping
    public ResponseEntity<AddItemInventoryResponse> addItemInventory(@Valid @RequestBody AddItemInventoryRequest addItemInventoryRequest) {
        return ResponseEntity.ok(itemInventoryService.addItemInventory(addItemInventoryRequest));
    }

    @PatchMapping("/{itemInventoryId}/details")
    public ResponseEntity<ItemInventory> updateDetails(
            @PathVariable final Integer itemInventoryId,
            @Valid @RequestBody InventoryDetailsUpdateRequest request
    ) {
        return ResponseEntity.ok(itemInventoryService.updateInventoryDetails(itemInventoryId, request));
    }

    @PatchMapping("/{itemInventoryId}/state")
    public ResponseEntity<ItemInventory> updateState(
            @PathVariable final Integer itemInventoryId,
            @Valid @RequestBody InventoryStateUpdateRequest request
    ) {
        return ResponseEntity.ok(itemInventoryService.updateInventoryState(itemInventoryId, request));
    }

    /**
     * Makes one of the item's existing catalog links its primary link. The link that was primary
     * becomes secondary, so the item still has exactly one. 404 for an unknown item, 409 when the item
     * has no link to that catalog item.
     */
    @PutMapping("/{itemInventoryId}/catalog-links/{externalCatalogItemId}/primary")
    public ResponseEntity<ItemInventory> makeCatalogLinkPrimary(
            @PathVariable final Integer itemInventoryId,
            @PathVariable final Integer externalCatalogItemId
    ) {
        return ResponseEntity.ok(itemInventoryService.makeCatalogLinkPrimary(itemInventoryId, externalCatalogItemId));
    }

    /**
     * Moves one of the item's secondary catalog links to another catalog item of the same catalog: the
     * repair for an item its catalog renumbered. The body names the new catalog item. The item's open
     * listings that named the old catalog item name the new one afterwards. 404 for an unknown item or an
     * unknown new catalog item; 409 when the item has no such link, when the link is the primary one, when
     * the item is already linked to the new catalog item, when the new one belongs to another catalog, or
     * when the new one is itself no longer listed.
     */
    @PutMapping("/{itemInventoryId}/catalog-links/{externalCatalogItemId}/replacement")
    public ResponseEntity<ItemInventory> replaceCatalogLink(
            @PathVariable final Integer itemInventoryId,
            @PathVariable final Integer externalCatalogItemId,
            @Valid @RequestBody CatalogLinkReplacementRequest request
    ) {
        return ResponseEntity.ok(itemInventoryService.replaceCatalogLink(
                itemInventoryId, externalCatalogItemId, request.getExternalCatalogItemId()));
    }

    @PatchMapping("/{itemInventoryId}/sale-intent")
    public ResponseEntity<ItemInventory> updateSaleIntent(
            @PathVariable final Integer itemInventoryId,
            @Valid @RequestBody SaleIntentUpdateRequest request
    ) {
        return ResponseEntity.ok(itemInventoryService.updateSaleIntent(itemInventoryId, request));
    }
}
