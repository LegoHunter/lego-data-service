package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.config.MarketplaceListingDraftProperties;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessIssue;
import io.legohunter.data.dto.BricklinkMarketplaceListing;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.ItemInventory;
import io.legohunter.data.dto.ItemInventoryExternalCatalogItem;
import io.legohunter.data.dto.ItemInventoryPhoto;
import io.legohunter.data.dto.MarketplaceListing;
import io.legohunter.data.enums.PhotoStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MarketplaceListingDraftBusinessValidatorTest {
    private MarketplaceListingDraftBusinessValidator validator;
    private MarketplaceListingDraftProperties properties;

    @BeforeEach
    void setUp() {
        validator = new MarketplaceListingDraftBusinessValidator();
        properties = new MarketplaceListingDraftProperties();
        properties.setEnvironmentCode("sandbox");
        properties.setNonProdBricklinkStockroomId("C");
    }

    @Test
    void normalizeMarketplaceCodeTrimsAndUppercasesValue() {
        assertThat(validator.normalizeMarketplaceCode(" bricklink ")).isEqualTo("BRICKLINK");
        assertThat(validator.normalizeMarketplaceCode(null)).isNull();
    }

    @Test
    void hardBlockersReturnsUnsupportedMarketplaceOnly() {
        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("KEEP", "RESERVED", false),
                "EBAY",
                Set.of(),
                null,
                null,
                properties
        );

        assertThat(blockers).singleElement()
                .satisfies(blocker -> assertThat(blocker.getCode()).isEqualTo("UNSUPPORTED_MARKETPLACE"));
    }

    @Test
    void hardBlockersDetectsInvalidInventoryAndMissingDraft() {
        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("KEEP", "RESERVED_FOR_ORDER", false),
                "BRICKLINK",
                Set.of(primaryBricklinkCatalogLink(303)),
                null,
                null,
                properties
        );

        assertThat(blockers).extracting("code")
                .containsExactly(
                        "INVENTORY_INACTIVE",
                        "INVENTORY_NOT_SELLABLE",
                        "INVENTORY_NOT_AVAILABLE",
                        "MISSING_MARKETPLACE_LISTING_DRAFT"
                );
    }

    /**
     * The states of an item that is not there to sell (HOMELAB-213): not confirmed as held, a custom model
     * not built yet, paid for but not received, decals that are on a model. Each is refused although the
     * item is active and its sale intent is SELLABLE, because only AVAILABLE is accepted.
     */
    @ParameterizedTest
    @ValueSource(strings = {"UNCONFIRMED", "NOT_BUILT", "NOT_RECEIVED", "APPLIED"})
    void aSellableActiveItemInAStateThatIsNotForSaleIsNotAvailable(String inventoryStateCode) {
        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("SELLABLE", inventoryStateCode, true),
                "BRICKLINK",
                Set.of(primaryBricklinkCatalogLink(303)),
                null,
                null,
                properties
        );

        assertThat(blockers).extracting("code")
                .containsExactly("INVENTORY_NOT_AVAILABLE", "MISSING_MARKETPLACE_LISTING_DRAFT");
    }

    @Test
    void anItemWithoutABricklinkLinkIsExcludedFromBricklinkAndNothingElseIsReported() {
        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("KEEP", "RESERVED_FOR_ORDER", false),
                "BRICKLINK",
                Set.of(),
                null,
                null,
                properties
        );

        assertThat(blockers).singleElement().satisfies(blocker -> {
            assertThat(blocker.getCode()).isEqualTo("EXCLUDED_FROM_BRICKLINK");
            assertThat(blocker.getMessage())
                    .isEqualTo("This item has no BrickLink catalog entry, so it is not sold on BrickLink. Nothing needs fixing.");
        });
    }

    @Test
    void severalBricklinkLinksWithoutAPrimaryOneNeedTheLinkNamed() {
        Set<ItemInventoryExternalCatalogItem> links = Set.of(bricklinkCatalogLink(303, false), bricklinkCatalogLink(304, false));

        assertThat(validator.hardBlockers(inventory("SELLABLE", "AVAILABLE", true), "BRICKLINK", links, null, null, properties))
                .extracting("code")
                .containsExactly("AMBIGUOUS_BRICKLINK_CATALOG_LINK", "MISSING_MARKETPLACE_LISTING_DRAFT");
        assertThat(validator.findBricklinkCatalogLink(links, null)).isEmpty();
        assertThat(validator.findBricklinkCatalogLink(links, 304)).isPresent();
    }

    @Test
    void aWoodenToyIsListedThroughItsSecondaryBricklinkLinkAndExcludedWithoutOne() {
        ItemInventoryExternalCatalogItem woodenEntry = ItemInventoryExternalCatalogItem.builder()
                .externalCatalogItemId(7001)
                .primary(true)
                .externalCatalogItem(io.legohunter.data.dto.ExternalCatalogItem.builder()
                        .externalCatalogItemId(7001)
                        .externalServiceId(io.legohunter.data.dto.ExternalService.Service.LEGO.getExternalServiceId())
                        .build())
                .build();

        assertThat(validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true), "BRICKLINK", Set.of(woodenEntry), null, null, properties))
                .extracting("code")
                .containsExactly("EXCLUDED_FROM_BRICKLINK");

        ItemInventoryExternalCatalogItem toyEarly = bricklinkCatalogLink(303, false);
        toyEarly.getExternalCatalogItem().setItemTypeCode("G");
        Set<ItemInventoryExternalCatalogItem> withBricklink = Set.of(woodenEntry, toyEarly);

        assertThat(validator.hasBricklinkCatalogLink(withBricklink)).isTrue();
        assertThat(validator.findBricklinkCatalogLink(withBricklink, null)).contains(toyEarly);
        assertThat(validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true), "BRICKLINK", withBricklink, null, null, properties))
                .extracting("code")
                .containsExactly("MISSING_MARKETPLACE_LISTING_DRAFT");
        // A gear lot needs no color: the draft is ready with none given.
        assertThat(validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true),
                "BRICKLINK",
                withBricklink,
                listing(101, new BigDecimal("12.00"), "DRAFT"),
                BricklinkMarketplaceListing.builder().marketplaceListingId(101).isStockRoom(true).stockRoomId("C").build(),
                properties))
                .isEmpty();
    }

    @Test
    void hardBlockersDetectsInvalidUnitPriceAndMissingNonProdBricklinkDetails() {
        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true),
                "BRICKLINK",
                Set.of(primaryBricklinkCatalogLink(303)),
                listing(101, new BigDecimal("0.00"), "DRAFT"),
                null,
                properties
        );

        assertThat(blockers).extracting("code")
                .containsExactly("INVALID_UNIT_PRICE", "MISSING_BRICKLINK_LISTING_DETAILS");
    }

    @Test
    void hardBlockersReportsInitialPricingPendingForUnpricedNonFixedDraft() {
        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true),
                "BRICKLINK",
                Set.of(primaryBricklinkCatalogLink(303)),
                listing(101, null, "DRAFT"),
                BricklinkMarketplaceListing.builder()
                        .marketplaceListingId(101)
                        .isStockRoom(true)
                        .stockRoomId("C")
                        .build(),
                properties
        );

        assertThat(blockers).singleElement()
                .satisfies(blocker -> assertThat(blocker.getCode()).isEqualTo("INITIAL_PRICE_PENDING"));
    }

    @Test
    void hardBlockersReportsMissingFixedUnitPriceForAnActiveListing() {
        MarketplaceListing activeListing = listing(101, null, "ACTIVE");
        activeListing.setFixedPrice(true);

        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true),
                "BRICKLINK",
                Set.of(primaryBricklinkCatalogLink(303)),
                activeListing,
                BricklinkMarketplaceListing.builder()
                        .marketplaceListingId(101)
                        .isStockRoom(true)
                        .stockRoomId("C")
                        .build(),
                properties
        );

        assertThat(blockers).singleElement()
                .satisfies(blocker -> {
                    assertThat(blocker.getCode()).isEqualTo("MISSING_FIXED_UNIT_PRICE");
                    assertThat(blocker.getMessage()).isEqualTo("Marketplace listing requires a fixed price and therefore must have a non-zero unitPrice before marketplace sync");
                });
    }

    @Test
    void hardBlockersDetectsMissingColorForColorSpecificBricklinkItem() {
        ItemInventoryExternalCatalogItem partLink = primaryBricklinkCatalogLink(303);
        partLink.getExternalCatalogItem().setItemTypeCode("PART");

        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true),
                "BRICKLINK",
                Set.of(partLink),
                listing(101, new BigDecimal("12.00"), "DRAFT"),
                BricklinkMarketplaceListing.builder()
                        .marketplaceListingId(101)
                        .isStockRoom(true)
                        .stockRoomId("C")
                        .build(),
                properties
        );

        assertThat(blockers).singleElement()
                .satisfies(blocker -> assertThat(blocker.getCode()).isEqualTo("MISSING_BRICKLINK_COLOR_ID"));
    }

    @Test
    void hardBlockersDetectsNonProdStockroomViolations() {
        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true),
                "BRICKLINK",
                Set.of(primaryBricklinkCatalogLink(303)),
                listing(101, new BigDecimal("12.00"), "DRAFT"),
                BricklinkMarketplaceListing.builder()
                        .marketplaceListingId(101)
                        .isStockRoom(false)
                        .stockRoomId("B")
                        .build(),
                properties
        );

        assertThat(blockers).extracting("code")
                .containsExactly("NON_PROD_BRICKLINK_STOCKROOM_REQUIRED", "NON_PROD_BRICKLINK_STOCKROOM_ID_REQUIRED");
    }

    @Test
    void hardBlockersDoesNotRequireStockroomDetailsInProduction() {
        properties.setProduction(true);

        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                inventory("SELLABLE", "AVAILABLE", true),
                "BRICKLINK",
                Set.of(primaryBricklinkCatalogLink(303)),
                listing(101, new BigDecimal("12.00"), "DRAFT"),
                null,
                properties
        );

        assertThat(blockers).isEmpty();
    }

    @Test
    void warningsWarnForSellableInventoryWithoutPhotosOnly() {
        ItemInventory sellable = inventory("SELLABLE", "AVAILABLE", true);
        ItemInventory keep = inventory("KEEP", "AVAILABLE", true);

        assertThat(validator.warnings(sellable, Set.of())).singleElement()
                .satisfies(warning -> {
                    assertThat(warning.getCode()).isEqualTo("MISSING_ITEM_INVENTORY_PHOTOS");
                    assertThat(warning.getSeverity()).isEqualTo("WARN");
                });
        assertThat(validator.warnings(keep, Set.of())).isEmpty();
        assertThat(validator.warnings(sellable, Set.of(ItemInventoryPhoto.builder()
                .itemInventoryId(202)
                .md5("photo-md5")
                .status(PhotoStatus.PROCESSED)
                .build()))).isEmpty();
    }

    @Test
    void findsPrimaryAndRequestedBricklinkCatalogLinks() {
        ItemInventoryExternalCatalogItem primaryBricklink = primaryBricklinkCatalogLink(303);
        ItemInventoryExternalCatalogItem alternateBricklink = bricklinkCatalogLink(304, false);
        ItemInventoryExternalCatalogItem unresolved = ItemInventoryExternalCatalogItem.builder()
                .externalCatalogItemId(306)
                .primary(true)
                .build();
        ItemInventoryExternalCatalogItem rebrickable = ItemInventoryExternalCatalogItem.builder()
                .externalCatalogItemId(305)
                .externalCatalogItem(ExternalCatalogItem.builder()
                        .externalCatalogItemId(305)
                        .externalServiceId(1)
                        .externalItemKey("6390-1")
                        .build())
                .primary(true)
                .build();

        Set<ItemInventoryExternalCatalogItem> links = Set.of(primaryBricklink, alternateBricklink, rebrickable, unresolved);

        assertThat(validator.findPrimaryBricklinkCatalogLink(links)).contains(primaryBricklink);
        assertThat(validator.findPrimaryBricklinkCatalogLink(Set.of(unresolved))).isEmpty();
        assertThat(validator.findBricklinkCatalogLink(links, null)).contains(primaryBricklink);
        assertThat(validator.findBricklinkCatalogLink(links, 304)).contains(alternateBricklink);
        assertThat(validator.findBricklinkCatalogLink(links, 305)).isEmpty();
        assertThat(validator.findBricklinkCatalogLink(links, 306)).isEmpty();
    }

    @Test
    void detectsOpenMarketplaceListingsExcludingCurrentListing() {
        MarketplaceListing draft = listing(101, new BigDecimal("12.00"), "DRAFT");
        MarketplaceListing removed = listing(102, new BigDecimal("12.00"), "REMOVED");
        MarketplaceListing ended = listing(103, new BigDecimal("12.00"), "ENDED");

        assertThat(validator.hasOpenListingForMarketplace(Set.of(draft, removed, ended), 2, null)).isTrue();
        assertThat(validator.hasOpenListingForMarketplace(Set.of(draft, removed, ended), 2, 101)).isFalse();
        assertThat(validator.isOpenListing(draft)).isTrue();
        assertThat(validator.isOpenListing(removed)).isFalse();
        assertThat(validator.isOpenListing(ended)).isFalse();
    }

    @Test
    void aLinkToAnItemBricklinkNoLongerListsBlocksANewLotAndOnlyWarnsForAPublishedOne() {
        ItemInventoryExternalCatalogItem ferry = bricklinkCatalogLink(303, false);
        ferry.getExternalCatalogItem().setItemTypeCode("G");
        ferry.getExternalCatalogItem().setExternalItemKey("ferry");
        ferry.getExternalCatalogItem().setItemName("Wooden Car Ferry");
        ferry.getExternalCatalogItem().setNoLongerListed(true);
        Set<ItemInventoryExternalCatalogItem> links = Set.of(ferry);
        ItemInventory sellable = inventory("SELLABLE", "AVAILABLE", true);
        BricklinkMarketplaceListing stockroom = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101).isStockRoom(true).stockRoomId("C").build();
        String message = "BrickLink no longer lists item ferry (Wooden Car Ferry): it was renumbered or removed. "
                + "Replace the item's catalog link with the current BrickLink item.";

        // No draft yet, and a draft: the lot is still to be created, and BrickLink would refuse it.
        assertThat(validator.hardBlockers(sellable, "BRICKLINK", links, null, null, properties))
                .extracting("code")
                .containsExactly("BRICKLINK_ITEM_NO_LONGER_LISTED", "MISSING_MARKETPLACE_LISTING_DRAFT");
        MarketplaceListing draft = listing(101, new BigDecimal("365.50"), "DRAFT");
        assertThat(validator.hardBlockers(sellable, "BRICKLINK", links, draft, stockroom, properties))
                .singleElement()
                .satisfies(blocker -> {
                    assertThat(blocker.getCode()).isEqualTo("BRICKLINK_ITEM_NO_LONGER_LISTED");
                    assertThat(blocker.getSeverity()).isEqualTo("BLOCKER");
                    assertThat(blocker.getMessage()).isEqualTo(message);
                });
        assertThat(validator.warnings(sellable, Set.of(photo()), links, draft)).isEmpty();

        // A lot BrickLink already holds is not blocked: it gets a warning.
        MarketplaceListing published = listing(101, new BigDecimal("365.50"), "ACTIVE");
        published.setExternalListingId("573208734");
        assertThat(validator.hardBlockers(sellable, "BRICKLINK", links, published, stockroom, properties)).isEmpty();
        assertThat(validator.warnings(sellable, Set.of(photo()), links, published))
                .singleElement()
                .satisfies(warning -> {
                    assertThat(warning.getCode()).isEqualTo("BRICKLINK_ITEM_NO_LONGER_LISTED");
                    assertThat(warning.getSeverity()).isEqualTo("WARN");
                    assertThat(warning.getMessage()).isEqualTo(message + " The lot is already on BrickLink and stays as it is.");
                });

        // A listed item, or one read without the flag, is neither.
        ferry.getExternalCatalogItem().setNoLongerListed(false);
        assertThat(validator.hardBlockers(sellable, "BRICKLINK", links, draft, stockroom, properties)).isEmpty();
        ferry.getExternalCatalogItem().setNoLongerListed(null);
        assertThat(validator.hardBlockers(sellable, "BRICKLINK", links, draft, stockroom, properties)).isEmpty();
        assertThat(validator.warnings(sellable, Set.of(photo()), links, published)).isEmpty();
    }

    private static ItemInventoryPhoto photo() {
        return ItemInventoryPhoto.builder().itemInventoryId(202).md5("photo-md5").status(PhotoStatus.PROCESSED).build();
    }

    private ItemInventory inventory(String saleIntentCode, String inventoryStateCode, boolean active) {
        ItemInventory inventory = new ItemInventory();
        inventory.setItemInventoryId(202);
        inventory.setSaleIntentCode(saleIntentCode);
        inventory.setInventoryStateCode(inventoryStateCode);
        inventory.setActive(active);
        return inventory;
    }

    private MarketplaceListing listing(Integer marketplaceListingId, BigDecimal unitPrice, String status) {
        return MarketplaceListing.builder()
                .marketplaceListingId(marketplaceListingId)
                .itemInventoryId(202)
                .listingExternalServiceId(2)
                .externalCatalogItemId(303)
                .listingStatusCode(status)
                .unitPrice(unitPrice)
                .currencyCode("USD")
                .build();
    }

    private ItemInventoryExternalCatalogItem primaryBricklinkCatalogLink(Integer externalCatalogItemId) {
        return bricklinkCatalogLink(externalCatalogItemId, true);
    }

    private ItemInventoryExternalCatalogItem bricklinkCatalogLink(Integer externalCatalogItemId, boolean primary) {
        return ItemInventoryExternalCatalogItem.builder()
                .itemInventoryId(202)
                .externalCatalogItemId(externalCatalogItemId)
                .primary(primary)
                .externalCatalogItem(ExternalCatalogItem.builder()
                        .externalCatalogItemId(externalCatalogItemId)
                        .externalServiceId(2)
                        .externalItemKey("6390-1")
                        .itemTypeCode("S")
                        .build())
                .build();
    }
}
