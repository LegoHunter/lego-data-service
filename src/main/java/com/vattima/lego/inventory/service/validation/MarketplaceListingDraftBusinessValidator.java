package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.config.MarketplaceListingDraftProperties;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessIssue;
import io.legohunter.data.bricklink.BricklinkInventoryColorPolicy;
import io.legohunter.data.dto.BricklinkMarketplaceListing;
import io.legohunter.data.dto.ItemInventory;
import io.legohunter.data.dto.ItemInventoryExternalCatalogItem;
import io.legohunter.data.dto.ItemInventoryPhoto;
import io.legohunter.data.dto.MarketplaceListing;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.legohunter.data.dto.ExternalService.Service.BRICKLINK;

@Component
public class MarketplaceListingDraftBusinessValidator {
    public static final String LISTING_STATUS_REMOVED = "REMOVED";
    public static final String LISTING_STATUS_ENDED = "ENDED";
    public static final String LISTING_STATUS_DRAFT = "DRAFT";
    public static final String SALE_INTENT_SELLABLE = "SELLABLE";
    public static final String INVENTORY_STATE_AVAILABLE = "AVAILABLE";
    public static final String SEVERITY_BLOCKER = "BLOCKER";
    public static final String SEVERITY_WARN = "WARN";
    public static final String EXCLUDED_FROM_BRICKLINK = "EXCLUDED_FROM_BRICKLINK";
    public static final String EXCLUDED_FROM_BRICKLINK_MESSAGE =
            "This item has no BrickLink catalog entry, so it is not sold on BrickLink. Nothing needs fixing.";
    public static final String AMBIGUOUS_BRICKLINK_CATALOG_LINK = "AMBIGUOUS_BRICKLINK_CATALOG_LINK";
    public static final String AMBIGUOUS_BRICKLINK_CATALOG_LINK_MESSAGE =
            "Inventory item has several BrickLink catalog links and none is primary; name the one to list with externalCatalogItemId";
    public static final String UNSUPPORTED_MARKETPLACE = "UNSUPPORTED_MARKETPLACE";
    public static final String UNSUPPORTED_MARKETPLACE_MESSAGE =
            "Only BRICKLINK marketplace listing drafts are supported in Phase 4";
    public static final String INVENTORY_INACTIVE = "INVENTORY_INACTIVE";
    public static final String INVENTORY_NOT_SELLABLE = "INVENTORY_NOT_SELLABLE";
    public static final String INVENTORY_NOT_AVAILABLE = "INVENTORY_NOT_AVAILABLE";
    public static final String BRICKLINK_CATALOG_LINK_NOT_FOUND = "BRICKLINK_CATALOG_LINK_NOT_FOUND";
    public static final String OPEN_MARKETPLACE_LISTING_ALREADY_EXISTS = "OPEN_MARKETPLACE_LISTING_ALREADY_EXISTS";
    public static final String BRICKLINK_DESCRIPTION_TOO_LONG = "BRICKLINK_DESCRIPTION_TOO_LONG";

    public String normalizeMarketplaceCode(String marketplaceCode) {
        return marketplaceCode == null ? null : marketplaceCode.trim().toUpperCase();
    }

    public List<MarketplaceListingReadinessIssue> hardBlockers(
            ItemInventory itemInventory,
            String marketplaceCode,
            Set<ItemInventoryExternalCatalogItem> catalogLinks,
            MarketplaceListing marketplaceListing,
            BricklinkMarketplaceListing bricklinkMarketplaceListing,
            MarketplaceListingDraftProperties properties
    ) {
        List<MarketplaceListingReadinessIssue> blockers = new ArrayList<>();
        if (!BRICKLINK.getServiceCode().equals(marketplaceCode)) {
            blockers.add(blocker(UNSUPPORTED_MARKETPLACE, UNSUPPORTED_MARKETPLACE_MESSAGE));
            return blockers;
        }
        if (!hasBricklinkCatalogLink(catalogLinks)) {
            // Not a fault: BrickLink's catalog does not list this item, so BrickLink is not a marketplace
            // for it (a wooden toy without a BrickLink entry, for one). Nothing else is worth reporting.
            blockers.add(blocker(EXCLUDED_FROM_BRICKLINK, EXCLUDED_FROM_BRICKLINK_MESSAGE));
            return blockers;
        }
        if (!Boolean.TRUE.equals(itemInventory.getActive())) {
            blockers.add(blocker(INVENTORY_INACTIVE,
                    "Inventory item must be active before it can be synced to a marketplace"));
        }
        if (!SALE_INTENT_SELLABLE.equals(itemInventory.getSaleIntentCode())) {
            blockers.add(blocker(INVENTORY_NOT_SELLABLE,
                    "Inventory item must have saleIntentCode SELLABLE before marketplace sync"));
        }
        if (!INVENTORY_STATE_AVAILABLE.equals(itemInventory.getInventoryStateCode())) {
            blockers.add(blocker(INVENTORY_NOT_AVAILABLE,
                    "Inventory item must have inventoryStateCode AVAILABLE before marketplace sync"));
        }
        if (findBricklinkCatalogLink(catalogLinks, null).isEmpty()) {
            blockers.add(blocker(AMBIGUOUS_BRICKLINK_CATALOG_LINK, AMBIGUOUS_BRICKLINK_CATALOG_LINK_MESSAGE));
        }
        Optional.ofNullable(marketplaceListing).ifPresentOrElse(listing -> {
            if (listing.getUnitPrice() == null) {
                if (LISTING_STATUS_DRAFT.equals(normalizeMarketplaceCode(listing.getListingStatusCode()))
                        && !Boolean.TRUE.equals(listing.getFixedPrice())) {
                    blockers.add(blocker("INITIAL_PRICE_PENDING",
                            "Pricing Plane must apply a positive initial unitPrice before marketplace sync"));
                } else {
                    blockers.add(blocker("MISSING_FIXED_UNIT_PRICE",
                            "Marketplace listing requires a fixed price and therefore must have a non-zero unitPrice before marketplace sync"));
                }
            } else if (listing.getUnitPrice().compareTo(BigDecimal.ZERO) <= 0) {
                blockers.add(blocker("INVALID_UNIT_PRICE",
                        "Marketplace listing must have a positive unitPrice before marketplace sync"));
            }
            if (!properties.isProduction()) {
                addNonProdBricklinkBlockers(blockers, bricklinkMarketplaceListing, properties);
            }
            findBricklinkCatalogLink(catalogLinks, listing.getExternalCatalogItemId())
                    .map(ItemInventoryExternalCatalogItem::getExternalCatalogItem)
                    .ifPresent(catalogItem -> {
                        BricklinkInventoryColorPolicy.Resolution color = BricklinkInventoryColorPolicy.resolve(
                                catalogItem.getItemTypeCode(),
                                bricklinkMarketplaceListing == null ? null : bricklinkMarketplaceListing.getColorId()
                        );
                        if (!color.valid()) {
                            blockers.add(blocker(color.errorCode(), color.message()));
                        }
                    });
        }, () -> blockers.add(blocker("MISSING_MARKETPLACE_LISTING_DRAFT",
                "Inventory item must have a marketplace listing draft before marketplace sync")));
        return blockers;
    }

    public List<MarketplaceListingReadinessIssue> warnings(ItemInventory itemInventory, Set<ItemInventoryPhoto> photos) {
        List<MarketplaceListingReadinessIssue> warnings = new ArrayList<>();
        if (SALE_INTENT_SELLABLE.equals(itemInventory.getSaleIntentCode()) && photos.isEmpty()) {
            warnings.add(MarketplaceListingReadinessIssue.builder()
                    .code("MISSING_ITEM_INVENTORY_PHOTOS")
                    .severity(SEVERITY_WARN)
                    .message("SELLABLE inventory item has no item_inventory_photos. Marketplace sync is allowed, but listing quality may be reduced.")
                    .build());
        }
        return warnings;
    }

    public Optional<ItemInventoryExternalCatalogItem> findPrimaryBricklinkCatalogLink(Set<ItemInventoryExternalCatalogItem> catalogLinks) {
        return catalogLinks.stream()
                .filter(link -> link.getExternalCatalogItem() != null)
                .filter(link -> BRICKLINK.getExternalServiceId().equals(link.getExternalCatalogItem().getExternalServiceId()))
                .filter(link -> Boolean.TRUE.equals(link.getPrimary()))
                .findFirst();
    }

    /** Whether the item is linked to any BrickLink catalog item, primary or not. */
    public boolean hasBricklinkCatalogLink(Set<ItemInventoryExternalCatalogItem> catalogLinks) {
        return !bricklinkCatalogLinks(catalogLinks).isEmpty();
    }

    /**
     * The BrickLink link a draft is made from. With a catalog item named, it is that link. Without one, it
     * is the primary BrickLink link, or else the item's only BrickLink link: a wooden toy is identified by
     * its wooden toys entry, and its BrickLink item is a secondary link. Empty when the named link is not a
     * BrickLink link of the item, when the item has no BrickLink link, or when it has several and none is
     * primary.
     */
    public Optional<ItemInventoryExternalCatalogItem> findBricklinkCatalogLink(
            Set<ItemInventoryExternalCatalogItem> catalogLinks,
            Integer externalCatalogItemId
    ) {
        if (externalCatalogItemId == null) {
            Optional<ItemInventoryExternalCatalogItem> primary = findPrimaryBricklinkCatalogLink(catalogLinks);
            if (primary.isPresent()) {
                return primary;
            }
            List<ItemInventoryExternalCatalogItem> bricklinkLinks = bricklinkCatalogLinks(catalogLinks);
            return bricklinkLinks.size() == 1 ? Optional.of(bricklinkLinks.get(0)) : Optional.empty();
        }
        return catalogLinks.stream()
                .filter(link -> externalCatalogItemId.equals(link.getExternalCatalogItemId()))
                .filter(link -> link.getExternalCatalogItem() != null)
                .filter(link -> BRICKLINK.getExternalServiceId().equals(link.getExternalCatalogItem().getExternalServiceId()))
                .findFirst();
    }

    private List<ItemInventoryExternalCatalogItem> bricklinkCatalogLinks(Set<ItemInventoryExternalCatalogItem> catalogLinks) {
        return catalogLinks.stream()
                .filter(link -> link.getExternalCatalogItem() != null)
                .filter(link -> BRICKLINK.getExternalServiceId().equals(link.getExternalCatalogItem().getExternalServiceId()))
                .toList();
    }

    public boolean hasOpenListingForMarketplace(
            Set<MarketplaceListing> listings,
            Integer listingExternalServiceId,
            Integer currentMarketplaceListingId
    ) {
        return listings.stream()
                .filter(listing -> listingExternalServiceId.equals(listing.getListingExternalServiceId()))
                .filter(listing -> currentMarketplaceListingId == null
                        || !currentMarketplaceListingId.equals(listing.getMarketplaceListingId()))
                .anyMatch(this::isOpenListing);
    }

    public boolean isOpenListing(MarketplaceListing listing) {
        return !LISTING_STATUS_REMOVED.equals(listing.getListingStatusCode())
                && !LISTING_STATUS_ENDED.equals(listing.getListingStatusCode());
    }

    private void addNonProdBricklinkBlockers(
            List<MarketplaceListingReadinessIssue> blockers,
            BricklinkMarketplaceListing bricklinkMarketplaceListing,
            MarketplaceListingDraftProperties properties
    ) {
        if (bricklinkMarketplaceListing == null) {
            blockers.add(blocker("MISSING_BRICKLINK_LISTING_DETAILS",
                    "Non-production BrickLink drafts must include BrickLink stockroom details before marketplace sync"));
            return;
        }
        if (!Boolean.TRUE.equals(bricklinkMarketplaceListing.getIsStockRoom())) {
            blockers.add(blocker("NON_PROD_BRICKLINK_STOCKROOM_REQUIRED",
                    "Non-production BrickLink drafts must remain stockroom-only before marketplace sync"));
        }
        if (!properties.getNonProdBricklinkStockroomId().equals(bricklinkMarketplaceListing.getStockRoomId())) {
            blockers.add(blocker("NON_PROD_BRICKLINK_STOCKROOM_ID_REQUIRED",
                    "Non-production BrickLink drafts must target stockroom "
                            + properties.getNonProdBricklinkStockroomId() + " before marketplace sync"));
        }
    }

    private MarketplaceListingReadinessIssue blocker(String code, String message) {
        return MarketplaceListingReadinessIssue.builder()
                .code(code)
                .severity(SEVERITY_BLOCKER)
                .message(message)
                .build();
    }
}
