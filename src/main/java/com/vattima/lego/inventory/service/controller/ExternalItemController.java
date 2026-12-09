package com.vattima.lego.inventory.service.controller;

import com.vattima.lego.inventory.service.exception.ValidationException;
import com.vattima.lego.inventory.service.logging.LogExecution;
import com.vattima.lego.inventory.service.validation.CatalogIdentityResolver;
import io.legohunter.data.dao.ExternalCatalogItemDao;
import io.legohunter.data.dao.LegoWoodenToyBricklinkPairDao;
import io.legohunter.data.dao.LegoWoodenToyCatalogDao;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.LegoWoodenToyCatalogEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/items")
@RequiredArgsConstructor
public class ExternalItemController {

    private static final int DEFAULT_WOODEN_TOYS_LIMIT = 50;
    private static final int MAX_WOODEN_TOYS_LIMIT = 200;

    private final ExternalCatalogItemDao externalCatalogItemDao;
    private final LegoWoodenToyCatalogDao legoWoodenToyCatalogDao;
    private final LegoWoodenToyBricklinkPairDao legoWoodenToyBricklinkPairDao;

    @GetMapping
    @LogExecution
    public ResponseEntity<Set<ExternalCatalogItem>> findAll() {
        return ResponseEntity.ok(externalCatalogItemDao.findAll());
    }

    @GetMapping("/{itemId}")
    @LogExecution
    public ResponseEntity<Optional<ExternalCatalogItem>> findBy(@PathVariable("itemId") Integer itemId) {
        return ResponseEntity.ok(externalCatalogItemDao.findByExternalCatalogItemId(itemId));
    }

    /**
     * The catalog item with this key. {@code catalogServiceCode} names the catalog to look in; omitted
     * means BrickLink. A miss answers 200 with an empty body.
     *
     * <p>{@code itemTypeCode} names the item type ({@code S}, {@code G} or {@code B} for BrickLink). It is
     * needed only when items of several types share the number; such a number without a type is a 400 that
     * lists the types.
     */
    @GetMapping("/number/{itemNumber}")
    @LogExecution
    public ResponseEntity<Optional<ExternalCatalogItem>> findByItemNumber(
            @PathVariable("itemNumber") String itemNumber,
            @RequestParam(name = "catalogServiceCode", required = false) String catalogServiceCode,
            @RequestParam(name = "itemTypeCode", required = false) String itemTypeCode) {
        Integer externalServiceId = CatalogIdentityResolver.catalogOf(catalogServiceCode).getExternalServiceId();
        return ResponseEntity.ok(CatalogIdentityResolver.findCatalogItem(
                externalCatalogItemDao, externalServiceId, itemTypeCode, itemNumber, "itemNumber", "itemTypeCode"));
    }

    /**
     * Searches the wooden toys catalog by Product Number, by words of a title, or both. One Product
     * Number can return several entries, because LEGO reused numbers; each entry carries the key that
     * names it at intake, and the BrickLink items offered for it: pairs the owner has confirmed first, then
     * what the number rule suggests.
     */
    @GetMapping("/lego-wooden-toys")
    @LogExecution
    public ResponseEntity<List<LegoWoodenToyCatalogEntry>> searchWoodenToys(
            @RequestParam(name = "productNumber", required = false) String productNumber,
            @RequestParam(name = "title", required = false) String title,
            @RequestParam(name = "limit", required = false) Integer limit) {
        if (isBlank(productNumber) && isBlank(title)) {
            throw new ValidationException("Wooden toys search needs productNumber, title, or both");
        }
        int effectiveLimit = limit == null ? DEFAULT_WOODEN_TOYS_LIMIT : limit;
        if (effectiveLimit < 1 || effectiveLimit > MAX_WOODEN_TOYS_LIMIT) {
            throw new ValidationException("Wooden toys search limit must be between 1 and " + MAX_WOODEN_TOYS_LIMIT);
        }
        List<LegoWoodenToyCatalogEntry> entries = legoWoodenToyCatalogDao.searchEntries(productNumber, title, effectiveLimit);
        // Each entry comes with the BrickLink items offered for it, so the owner can name one at intake.
        entries.forEach(entry -> entry.setBricklinkCandidates(
                legoWoodenToyBricklinkPairDao.findCandidates(entry.getExternalCatalogItemId())));
        return ResponseEntity.ok(entries);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
