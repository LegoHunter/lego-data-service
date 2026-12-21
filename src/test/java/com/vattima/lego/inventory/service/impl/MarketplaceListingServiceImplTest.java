package com.vattima.lego.inventory.service.impl;

import com.vattima.lego.inventory.service.config.MarketplaceListingDraftProperties;
import com.vattima.lego.inventory.service.dto.BricklinkListingDraftRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingDraftCreateRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingDraftResponse;
import com.vattima.lego.inventory.service.dto.MarketplaceListingDraftUpdateRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessResponse;
import com.vattima.lego.inventory.service.dto.MarketplaceListingSyncRequestCancelRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingSyncRequestCreateRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingSyncRequestPreviewResponse;
import com.vattima.lego.inventory.service.exception.NotFoundException;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessIssue;
import com.vattima.lego.inventory.service.exception.MarketplaceListingBlockedException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import com.vattima.lego.inventory.service.validation.MarketplaceListingDraftBusinessValidator;
import io.legohunter.data.dao.BricklinkLotTextSource;
import io.legohunter.data.dao.ExternalImageAlbumDao;
import io.legohunter.data.dao.BricklinkMarketplaceListingDao;
import io.legohunter.data.dao.ExternalServiceDao;
import io.legohunter.data.dao.ItemInventoryDao;
import io.legohunter.data.dao.ItemInventoryExternalCatalogItemDao;
import io.legohunter.data.dao.ItemInventoryPhotoDao;
import io.legohunter.data.dao.MarketplaceListingDao;
import io.legohunter.data.dao.MarketplaceListingSyncRequestDao;
import io.legohunter.data.dto.ExternalImageAlbum;
import io.legohunter.data.dto.BricklinkMarketplaceListing;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.ExternalService;
import io.legohunter.data.dto.ItemInventory;
import io.legohunter.data.dto.ItemInventoryExternalCatalogItem;
import io.legohunter.data.dto.ItemInventoryPhoto;
import io.legohunter.data.dto.MarketplaceListing;
import io.legohunter.data.dto.MarketplaceListingSyncRequest;
import io.legohunter.data.enums.PhotoStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MarketplaceListingServiceImplTest {
    @Mock private BricklinkMarketplaceListingDao bricklinkMarketplaceListingDao;
    @Mock private ExternalServiceDao externalServiceDao;
    @Mock private ItemInventoryDao itemInventoryDao;
    @Mock private ItemInventoryExternalCatalogItemDao itemInventoryExternalCatalogItemDao;
    @Mock private ItemInventoryPhotoDao itemInventoryPhotoDao;
    @Mock private MarketplaceListingDao marketplaceListingDao;
    @Mock private MarketplaceListingSyncRequestDao marketplaceListingSyncRequestDao;
    @Mock private ExternalImageAlbumDao externalImageAlbumDao;

    private MarketplaceListingDraftProperties properties;
    private MarketplaceListingServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new MarketplaceListingDraftProperties();
        properties.setEnvironmentCode("sandbox");
        properties.setNonProdBricklinkStockroomId("C");
        service = new MarketplaceListingServiceImpl(
                bricklinkMarketplaceListingDao,
                externalServiceDao,
                itemInventoryDao,
                itemInventoryExternalCatalogItemDao,
                itemInventoryPhotoDao,
                marketplaceListingDao,
                marketplaceListingSyncRequestDao,
                new MarketplaceListingDraftBusinessValidator(),
                properties,
                new BricklinkLotTextSource(externalImageAlbumDao, itemInventoryPhotoDao)
        );
    }

    @Test
    void createDraftPersistsLocalMarketplaceAndBricklinkRowsWithNonProdStockroomSafetyAndPhotoWarning() {
        ItemInventory inventory = inventory("KEEP", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), new BigDecimal("125.00"), "DRAFT");
        BricklinkMarketplaceListing persistedBricklink = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .isStockRoom(true)
                .stockRoomId("C")
                .environmentCode("sandbox")
                .build();
        stubCreateInputs(inventory, Set.of(), persistedListing, persistedBricklink);

        MarketplaceListingDraftResponse response = service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("bricklink")
                .updateSaleIntentToSellable(true)
                .saleIntentNote("ready to list")
                .unitPrice(new BigDecimal("125.00"))
                .currencyCode("USD")
                .fixedPrice(true)
                .bricklink(BricklinkListingDraftRequest.builder()
                        .isStockRoom(false)
                        .stockRoomId("B")
                        .remarks("seller notes")
                        .build())
                .build());

        assertThat(response.getMarketplaceListing()).isSameAs(persistedListing);
        assertThat(response.getBricklinkMarketplaceListing()).isSameAs(persistedBricklink);
        assertThat(response.getReadiness().isReadyForMarketplaceSync()).isTrue();
        assertThat(response.getReadiness().getWarnings()).singleElement()
                .satisfies(warning -> assertThat(warning.getCode()).isEqualTo("MISSING_ITEM_INVENTORY_PHOTOS"));
        verify(itemInventoryDao).updateSaleIntent(202, "SELLABLE", null, "ready to list");

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).insert(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getIsStockRoom()).isTrue();
        assertThat(bricklinkCaptor.getValue().getStockRoomId()).isEqualTo("C");
        assertThat(bricklinkCaptor.getValue().getEnvironmentCode()).isEqualTo("sandbox");
        assertThat(bricklinkCaptor.getValue().getLastRemoteSafetyStatusCode()).isEqualTo("NOT_VERIFIED");
        assertThat(bricklinkCaptor.getValue().getColorId()).isZero();
    }

    @Test
    void createDraftAllowsMissingUnitPriceSoPricingPlaneCanPopulateItLater() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), null, "DRAFT");
        BricklinkMarketplaceListing persistedBricklink = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .isStockRoom(true)
                .stockRoomId("C")
                .environmentCode("sandbox")
                .build();
        stubCreateInputs(inventory, Set.of(), persistedListing, persistedBricklink);

        MarketplaceListingDraftResponse response = service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .currencyCode("USD")
                .build());

        assertThat(response.getMarketplaceListing().getUnitPrice()).isNull();
        assertThat(response.getReadiness().isReadyForMarketplaceSync()).isFalse();
        assertThat(response.getReadiness().getBlockers()).extracting("code")
                .contains("INITIAL_PRICE_PENDING");
    }

    @Test
    void createDraftRejectsDuplicateOpenListingForSameMarketplace() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(listing(101, 202, new BigDecimal("10.00"), "DRAFT")));

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e, "OPEN_MARKETPLACE_LISTING_ALREADY_EXISTS",
                "Inventory item already has an open marketplace listing for BRICKLINK"));
    }

    @Test
    void createDraftRejectsNonzeroSetColor() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202))
                .thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of());

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("125.00"))
                .bricklink(BricklinkListingDraftRequest.builder().colorId(1).build())
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e, "INVALID_BRICKLINK_COLOR_ID",
                "BrickLink SET inventory must use colorId 0 (Not Applicable)"));
        // The color is checked before anything is written, so no listing row is left behind.
        verify(marketplaceListingDao, never()).insert(any());
    }

    @Test
    void createDraftDoesNotForceStockroomOrUpdateSaleIntentWhenProductionAndAlreadySellable() {
        properties.setProduction(true);
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), new BigDecimal("125.00"), "DRAFT");
        BricklinkMarketplaceListing persistedBricklink = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .build();
        stubCreateInputs(inventory, Set.of(), persistedListing, persistedBricklink);

        service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .updateSaleIntentToSellable(true)
                .unitPrice(new BigDecimal("125.00"))
                .currencyCode("USD")
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).insert(bricklinkCaptor.capture());
        // Not forced into a stockroom in PROD, but the NOT NULL flags still get a value.
        assertThat(bricklinkCaptor.getValue().getIsStockRoom()).isFalse();
        assertThat(bricklinkCaptor.getValue().getIsRetain()).isFalse();
        assertThat(bricklinkCaptor.getValue().getStockRoomId()).isNull();
        assertThat(bricklinkCaptor.getValue().getEnvironmentCode()).isNull();
        verify(itemInventoryDao, never()).updateSaleIntent(any(), any(), any(), any());
    }

    @Test
    void createDraftDefaultsIsRetainWhenTheRequestLeavesItOut() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), new BigDecimal("999.99"), "DRAFT");
        stubCreateInputs(inventory, Set.of(), persistedListing, bricklinkDraft(null));

        // The SANDBOX request that returned 500: stockroom set, isRetain left out.
        service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("999.99"))
                .currencyCode("USD")
                .fixedPrice(true)
                .bricklink(BricklinkListingDraftRequest.builder().isStockRoom(true).stockRoomId("C").build())
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).insert(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getIsRetain()).isFalse();
        assertThat(bricklinkCaptor.getValue().getIsStockRoom()).isTrue();
    }

    @Test
    void createDraftKeepsAnExplicitIsRetain() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), new BigDecimal("10.00"), "DRAFT");
        stubCreateInputs(inventory, Set.of(), persistedListing, bricklinkDraft(null));

        service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("10.00"))
                .currencyCode("USD")
                .bricklink(BricklinkListingDraftRequest.builder().isRetain(true).build())
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).insert(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getIsRetain()).isTrue();
    }

    @Test
    void createDraftWithoutBricklinkDetailsStillFillsTheRequiredFlags() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), new BigDecimal("10.00"), "DRAFT");
        stubCreateInputs(inventory, Set.of(), persistedListing, bricklinkDraft(null));

        service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("10.00"))
                .currencyCode("USD")
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).insert(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getIsRetain()).isFalse();
        assertThat(bricklinkCaptor.getValue().getIsStockRoom()).isTrue();
        assertThat(bricklinkCaptor.getValue().getStockRoomId()).isEqualTo("C");
    }

    @Test
    void createDraftRejectsMissingInventory() {
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryDao.findByItemInventoryId(404)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(404)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Item inventory was not found: 404");
    }

    @Test
    void createDraftRejectsMissingBricklinkCatalogLink() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of());

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e, "EXCLUDED_FROM_BRICKLINK",
                "This item has no BrickLink catalog entry, so it is not sold on BrickLink; no draft is created"));
        verify(marketplaceListingDao, never()).insert(any(MarketplaceListing.class));
        verify(bricklinkMarketplaceListingDao, never()).insert(any(BricklinkMarketplaceListing.class));
    }

    @Test
    void createDraftOfAWoodenToyUsesItsSecondaryBricklinkLink() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), new BigDecimal("125.00"), "DRAFT");
        BricklinkMarketplaceListing persistedBricklink = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .isStockRoom(true)
                .stockRoomId("C")
                .environmentCode("sandbox")
                .colorId(0)
                .build();
        stubCreateInputs(inventory, Set.of(), persistedListing, persistedBricklink);
        ItemInventoryExternalCatalogItem woodenEntry = ItemInventoryExternalCatalogItem.builder()
                .itemInventoryId(202)
                .externalCatalogItemId(7001)
                .primary(true)
                .externalCatalogItem(ExternalCatalogItem.builder()
                        .externalCatalogItemId(7001)
                        .externalServiceId(1)
                        .externalItemKey("330-ferry-1957")
                        .itemName("Ferry")
                        .itemTypeCode("W")
                        .build())
                .build();
        ItemInventoryExternalCatalogItem toyEarly = ItemInventoryExternalCatalogItem.builder()
                .itemInventoryId(202)
                .externalCatalogItemId(303)
                .primary(false)
                .externalCatalogItem(ExternalCatalogItem.builder()
                        .externalCatalogItemId(303)
                        .externalServiceId(2)
                        .externalItemKey("330")
                        .itemName("Wooden Ferry")
                        .itemTypeCode("G")
                        .build())
                .build();
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(woodenEntry, toyEarly));

        MarketplaceListingDraftResponse response = service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("125.00"))
                .currencyCode("USD")
                .fixedPrice(true)
                .build());

        ArgumentCaptor<MarketplaceListing> listingCaptor = ArgumentCaptor.forClass(MarketplaceListing.class);
        verify(marketplaceListingDao).insert(listingCaptor.capture());
        assertThat(listingCaptor.getValue().getExternalCatalogItemId()).isEqualTo(303);
        assertThat(listingCaptor.getValue().getTitle()).isEqualTo("Wooden Ferry");
        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).insert(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getColorId()).isZero();
        assertThat(response.getReadiness().isReadyForMarketplaceSync()).isTrue();
    }

    @Test
    void createDraftRejectsMissingMarketplaceExternalService() {
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Marketplace external service was not found: BRICKLINK");
    }

    @Test
    void createDraftReportsEveryFailingCheckAtOnce() {
        ItemInventory inventory = inventory("KEEP", "SOLD", false);
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .bricklink(BricklinkListingDraftRequest.builder().colorId(5).build())
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> {
                    assertThat(e).hasMessage("Marketplace listing draft was not created");
                    assertThat(e.getBlockers()).extracting(MarketplaceListingReadinessIssue::getCode)
                            .containsExactly(
                                    "INVENTORY_INACTIVE",
                                    "INVENTORY_NOT_SELLABLE",
                                    "INVENTORY_NOT_AVAILABLE",
                                    "INVALID_BRICKLINK_COLOR_ID"
                            );
                    assertThat(e.getBlockers()).allSatisfy(blocker -> {
                        assertThat(blocker.getSeverity()).isEqualTo("BLOCKER");
                        assertThat(blocker.getMessage()).isNotBlank();
                    });
                });
        verify(marketplaceListingDao, never()).insert(any());
        verify(bricklinkMarketplaceListingDao, never()).insert(any());
    }

    @Test
    void createDraftRejectsInactiveInventory() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", false);
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e, "INVENTORY_INACTIVE",
                "Inventory item must be active before creating a marketplace listing draft"));
    }

    @Test
    void createDraftRejectsNonSellableInventoryWhenNotUpdatingSaleIntent() {
        ItemInventory inventory = inventory("KEEP", "AVAILABLE", true);
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e, "INVENTORY_NOT_SELLABLE",
                "Inventory item must have saleIntentCode SELLABLE before creating a marketplace listing draft"));

        verify(itemInventoryDao, never()).updateSaleIntent(any(), any(), any(), any());
    }

    @Test
    void createDraftRejectsUnavailableInventory() {
        ItemInventory inventory = inventory("SELLABLE", "RESERVED_FOR_ORDER", true);
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e, "INVENTORY_NOT_AVAILABLE",
                "Inventory item must have inventoryStateCode AVAILABLE before creating a marketplace listing draft"));
    }

    /** HOMELAB-213: an item in one of these states is not there to sell, so no draft is created for it. */
    @ParameterizedTest
    @ValueSource(strings = {"UNCONFIRMED", "NOT_BUILT", "NOT_RECEIVED", "APPLIED"})
    void createDraftRejectsAnItemInAStateThatIsNotForSale(String inventoryStateCode) {
        ItemInventory inventory = inventory("SELLABLE", inventoryStateCode, true);
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e, "INVENTORY_NOT_AVAILABLE",
                "Inventory item must have inventoryStateCode AVAILABLE before creating a marketplace listing draft"));

        verify(marketplaceListingDao, never()).insert(any());
    }

    @Test
    void evaluateReadinessReturnsBlockersAndDoesNotWarnForKeepInventoryWithoutPhotos() {
        ItemInventory inventory = inventory("KEEP", "RESERVED_FOR_ORDER", false);
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of());
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of());
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of());

        MarketplaceListingReadinessResponse response = service.evaluateReadiness(202, null);

        assertThat(response.isReadyForMarketplaceSync()).isFalse();
        assertThat(response.getBlockers()).extracting("code")
                .containsExactly("EXCLUDED_FROM_BRICKLINK");
        assertThat(response.getWarnings()).isEmpty();
    }

    @Test
    void evaluateReadinessDoesNotWarnWhenSellableInventoryHasPhotos() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing listing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(listing));
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101))
                .thenReturn(Optional.of(BricklinkMarketplaceListing.builder()
                        .marketplaceListingId(101)
                        .isStockRoom(true)
                        .stockRoomId("C")
                        .build()));
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of(ItemInventoryPhoto.builder()
                .itemInventoryId(202)
                .md5("photo-md5")
                .status(PhotoStatus.PROCESSED)
                .build()));

        MarketplaceListingReadinessResponse response = service.evaluateReadiness(202, "BRICKLINK");

        assertThat(response.isReadyForMarketplaceSync()).isTrue();
        assertThat(response.getWarnings()).isEmpty();
    }

    @Test
    void findByMarketplaceListingIdReturnsListingAndReadiness() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing listing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        BricklinkMarketplaceListing bricklink = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .isStockRoom(true)
                .stockRoomId("C")
                .build();
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(listing));
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(bricklink), Optional.of(bricklink));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(listing));
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of());

        MarketplaceListingDraftResponse response = service.findByMarketplaceListingId(101);

        assertThat(response.getMarketplaceListing()).isSameAs(listing);
        assertThat(response.getBricklinkMarketplaceListing()).isSameAs(bricklink);
        assertThat(response.getReadiness().isReadyForMarketplaceSync()).isTrue();
    }

    @Test
    void findByMarketplaceListingIdHandlesUnsupportedMarketplaceAsNotReady() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing ebayListing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        ebayListing.setListingExternalServiceId(3);
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(ebayListing));
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.empty());
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(ebayListing));
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of());

        MarketplaceListingDraftResponse response = service.findByMarketplaceListingId(101);

        assertThat(response.getReadiness().isReadyForMarketplaceSync()).isFalse();
        assertThat(response.getReadiness().getMarketplaceCode()).isEqualTo("3");
        assertThat(response.getReadiness().getBlockers()).singleElement()
                .satisfies(blocker -> assertThat(blocker.getCode()).isEqualTo("UNSUPPORTED_MARKETPLACE"));
    }

    @Test
    void findByItemInventoryIdRejectsMissingInventory() {
        when(itemInventoryDao.findByItemInventoryId(404)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findByItemInventoryId(404))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Item inventory was not found: 404");
    }

    @Test
    void findByItemInventoryIdReturnsAllDraftsForInventory() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing listing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        BricklinkMarketplaceListing bricklink = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .isStockRoom(true)
                .stockRoomId("C")
                .build();
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(listing), Set.of(listing));
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(bricklink), Optional.of(bricklink));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of());

        Set<MarketplaceListingDraftResponse> response = service.findByItemInventoryId(202);

        assertThat(response).singleElement()
                .satisfies(draft -> assertThat(draft.getMarketplaceListing()).isSameAs(listing));
    }

    @Test
    void updateDraftPatchesMarketplaceAndBricklinkRows() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        MarketplaceListing updated = listing(101, 202, new BigDecimal("15.00"), "DRAFT");
        BricklinkMarketplaceListing existingBricklink = BricklinkMarketplaceListing.builder().marketplaceListingId(101).build();
        BricklinkMarketplaceListing updatedBricklink = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .isStockRoom(true)
                .stockRoomId("C")
                .environmentCode("sandbox")
                .build();
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(existing));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(existing), Set.of(updated));
        when(marketplaceListingDao.update(existing)).thenReturn(updated);
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(existingBricklink), Optional.of(updatedBricklink));
        when(bricklinkMarketplaceListingDao.update(existingBricklink)).thenReturn(updatedBricklink);
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of());

        MarketplaceListingDraftResponse response = service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .unitPrice(new BigDecimal("15.00"))
                .title("Updated title")
                .bricklink(BricklinkListingDraftRequest.builder().bulk(2).build())
                .build());

        assertThat(response.getMarketplaceListing()).isSameAs(updated);
        assertThat(existing.getUnitPrice()).isEqualByComparingTo("15.00");
        assertThat(existing.getTitle()).isEqualTo("Updated title");
        assertThat(existingBricklink.getBulk()).isEqualTo(2);
        assertThat(existingBricklink.getIsStockRoom()).isTrue();
    }

    @Test
    void updateDraftKeepsBricklinkFieldsThatThePatchLeavesOut() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        BricklinkMarketplaceListing stored = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .colorName("Not Applicable")
                .bulk(3)
                .isRetain(true)
                .isStockRoom(true)
                .stockRoomId("C")
                .tierQuantity1(5)
                .tierPrice1(new BigDecimal("9.00"))
                .myWeight(new BigDecimal("1486"))
                .remarks("stored remarks")
                .build();
        stubUpdateInputs(inventory, existing, stored);

        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .bricklink(BricklinkListingDraftRequest.builder().saleRate(10).build())
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).update(bricklinkCaptor.capture());
        BricklinkMarketplaceListing saved = bricklinkCaptor.getValue();
        assertThat(saved.getSaleRate()).isEqualTo(10);
        assertThat(saved.getColorName()).isEqualTo("Not Applicable");
        assertThat(saved.getBulk()).isEqualTo(3);
        assertThat(saved.getIsRetain()).isTrue();
        assertThat(saved.getTierQuantity1()).isEqualTo(5);
        assertThat(saved.getTierPrice1()).isEqualByComparingTo("9.00");
        assertThat(saved.getMyWeight()).isEqualByComparingTo("1486");
        assertThat(saved.getRemarks()).isEqualTo("stored remarks");
    }

    @Test
    void updateDraftChangesTheBricklinkFieldsThePatchSupplies() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        BricklinkMarketplaceListing stored = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .bulk(3)
                .isRetain(true)
                .isStockRoom(true)
                .stockRoomId("C")
                .remarks("stored remarks")
                .build();
        stubUpdateInputs(inventory, existing, stored);

        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .bricklink(BricklinkListingDraftRequest.builder().isRetain(false).bulk(1).remarks("new remarks").build())
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).update(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getIsRetain()).isFalse();
        assertThat(bricklinkCaptor.getValue().getBulk()).isEqualTo(1);
        assertThat(bricklinkCaptor.getValue().getRemarks()).isEqualTo("new remarks");
    }

    @Test
    void updateDraftFillsTheRequiredFlagsOnAStoredRowThatLacksThem() {
        properties.setProduction(true);
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        BricklinkMarketplaceListing stored = BricklinkMarketplaceListing.builder().marketplaceListingId(101).build();
        stubUpdateInputs(inventory, existing, stored);

        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .bricklink(BricklinkListingDraftRequest.builder().bulk(2).build())
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).update(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getIsRetain()).isFalse();
        assertThat(bricklinkCaptor.getValue().getIsStockRoom()).isFalse();
    }

    @Test
    void updateDraftKeepsTheSafetyResultTheIngressRecordedForTheRemoteLot() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "ACTIVE");
        BricklinkMarketplaceListing stored = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .bricklinkInventoryId(569402768)
                .isRetain(false)
                .isStockRoom(true)
                .stockRoomId("C")
                .lastRemoteSafetyStatusCode("VERIFIED")
                .lastRemoteSafetyMessage("Local listing passed BrickLink create safety checks")
                .build();
        stubUpdateInputs(inventory, existing, stored);

        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .bricklink(BricklinkListingDraftRequest.builder().saleRate(0).build())
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).update(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getLastRemoteSafetyStatusCode()).isEqualTo("VERIFIED");
        assertThat(bricklinkCaptor.getValue().getLastRemoteSafetyMessage())
                .isEqualTo("Local listing passed BrickLink create safety checks");
    }

    @Test
    void updateDraftFillsTheSafetyPlaceholderOnARowTheIngressNeverChecked() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        BricklinkMarketplaceListing stored = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .isRetain(false)
                .isStockRoom(true)
                .stockRoomId("C")
                .build();
        stubUpdateInputs(inventory, existing, stored);

        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .bricklink(BricklinkListingDraftRequest.builder().bulk(2).build())
                .build());

        ArgumentCaptor<BricklinkMarketplaceListing> bricklinkCaptor = ArgumentCaptor.forClass(BricklinkMarketplaceListing.class);
        verify(bricklinkMarketplaceListingDao).update(bricklinkCaptor.capture());
        assertThat(bricklinkCaptor.getValue().getLastRemoteSafetyStatusCode()).isEqualTo("NOT_VERIFIED");
    }

    @Test
    void updateDraftCanCreateMissingBricklinkDetails() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        MarketplaceListing updated = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        BricklinkMarketplaceListing insertedBricklink = BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .isStockRoom(true)
                .stockRoomId("C")
                .environmentCode("sandbox")
                .build();
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(existing));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(existing), Set.of(updated));
        when(marketplaceListingDao.update(existing)).thenReturn(updated);
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.empty(), Optional.of(insertedBricklink));
        when(bricklinkMarketplaceListingDao.insert(any(BricklinkMarketplaceListing.class))).thenReturn(insertedBricklink);
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of());

        MarketplaceListingDraftResponse response = service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .externalCatalogItemId(303)
                .listingStatusCode("DRAFT")
                .description("updated")
                .privateNotes("private")
                .currencyCode("USD")
                .fixedPrice(true)
                .build());

        assertThat(response.getBricklinkMarketplaceListing()).isSameAs(insertedBricklink);
        verify(bricklinkMarketplaceListingDao).insert(any(BricklinkMarketplaceListing.class));
        assertThat(existing.getDescription()).isEqualTo("updated");
        assertThat(existing.getPrivateNotes()).isEqualTo("private");
        assertThat(existing.getFixedPrice()).isTrue();
    }

    @Test
    void updateDraftRejectsRequestedCatalogLinkThatDoesNotBelongToBricklink() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(existing));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of());
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));

        // The item has no catalog links at all: the requested link is missing, and so is the draft's own.
        assertThatThrownBy(() -> service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .externalCatalogItemId(999)
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> {
                    assertThat(e).hasMessage("Marketplace listing draft was not updated");
                    assertThat(e.getBlockers())
                            .extracting(MarketplaceListingReadinessIssue::getCode, MarketplaceListingReadinessIssue::getMessage)
                            .containsExactly(
                                    org.assertj.core.groups.Tuple.tuple(
                                            "BRICKLINK_CATALOG_LINK_NOT_FOUND",
                                            "Inventory item must have the requested BrickLink catalog link"),
                                    org.assertj.core.groups.Tuple.tuple(
                                            "BRICKLINK_CATALOG_LINK_NOT_FOUND",
                                            "Marketplace listing must have its selected BrickLink catalog link")
                            );
                });
        verify(marketplaceListingDao, never()).update(any());
    }

    @Test
    void removeDraftMarksListingRemoved() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("12.00"), "DRAFT");
        MarketplaceListing removed = listing(101, 202, new BigDecimal("12.00"), "REMOVED");
        removed.setEndedAt(java.time.ZonedDateTime.now());
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(existing));
        when(marketplaceListingDao.update(existing)).thenReturn(removed);
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(removed));
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of());
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.empty());

        MarketplaceListingDraftResponse response = service.removeDraft(101);

        assertThat(existing.getListingStatusCode()).isEqualTo("REMOVED");
        assertThat(existing.getEndedAt()).isNotNull();
        assertThat(response.getMarketplaceListing()).isSameAs(removed);
    }

    @Test
    void previewListingCreateSyncRequestReturnsCandidateAndReadinessBlockersWithoutWriting() {
        MarketplaceListing listing = listing(101, 202, null, "DRAFT");
        stubReadyListing(listing, bricklinkDraft(null));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                101,
                "LISTING_CREATE",
                Set.of("PENDING", "CLAIMED")
        )).thenReturn(Set.of());

        MarketplaceListingSyncRequestPreviewResponse response = service.previewListingCreateSyncRequest(101);

        assertThat(response.isReadyForSyncRequest()).isFalse();
        assertThat(response.getSyncRequestCandidate().getSyncRequestTypeCode()).isEqualTo("LISTING_CREATE");
        assertThat(response.getSyncRequestCandidate().getRequestedUnitPrice()).isNull();
        assertThat(response.getBlockers()).extracting("code").contains("INITIAL_PRICE_PENDING");
        verify(marketplaceListingSyncRequestDao, never()).insert(any());
    }

    @Test
    void aDraftWhoseLotDescriptionIsTooLongCannotBeSentToBricklink() {
        // HOMELAB-82: a draft saved before its album link arrived can outgrow 255 characters.
        MarketplaceListing listing = listing(101, 202, new BigDecimal("42.125"), "DRAFT");
        listing.setDescription("x".repeat(220));
        stubReadyListing(listing, bricklinkDraft(null));
        when(externalImageAlbumDao.findByExternalServiceIdAndItemInventoryId(10, 202)).thenReturn(Optional.of(
                ExternalImageAlbum.builder().albumUrl("https://www.flickr.com/photos/205153404@N04/sets/72177720336783526/").build()));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                101,
                "LISTING_CREATE",
                Set.of("PENDING", "CLAIMED")
        )).thenReturn(Set.of());

        assertThatThrownBy(() -> service.createListingCreateSyncRequest(101, null))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertThat(e.getBlockers())
                        .extracting(MarketplaceListingReadinessIssue::getCode).contains("BRICKLINK_DESCRIPTION_TOO_LONG"));
        verify(marketplaceListingSyncRequestDao, never()).insert(any());
    }

    @Test
    void createListingCreateSyncRequestPersistsPendingRequestWhenDraftIsReady() {
        MarketplaceListing listing = listing(101, 202, new BigDecimal("42.125"), "DRAFT");
        MarketplaceListingSyncRequest inserted = syncRequest(900L, 101, "LISTING_CREATE", "PENDING");
        stubReadyListing(listing, bricklinkDraft(null));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                101,
                "LISTING_CREATE",
                Set.of("PENDING", "CLAIMED")
        )).thenReturn(Set.of());
        when(marketplaceListingSyncRequestDao.insert(any(MarketplaceListingSyncRequest.class))).thenReturn(inserted);

        MarketplaceListingSyncRequestPreviewResponse response = service.createListingCreateSyncRequest(101,
                MarketplaceListingSyncRequestCreateRequest.builder()
                        .syncReasonCode("manual_approval")
                        .maxAttempts(5)
                        .build());

        assertThat(response.isReadyForSyncRequest()).isTrue();
        assertThat(response.getSyncRequest()).isSameAs(inserted);
        ArgumentCaptor<MarketplaceListingSyncRequest> captor = ArgumentCaptor.forClass(MarketplaceListingSyncRequest.class);
        verify(marketplaceListingSyncRequestDao).insert(captor.capture());
        assertThat(captor.getValue().getSyncRequestTypeCode()).isEqualTo("LISTING_CREATE");
        assertThat(captor.getValue().getSyncRequestStatusCode()).isEqualTo("PENDING");
        assertThat(captor.getValue().getSyncReasonCode()).isEqualTo("MANUAL_APPROVAL");
        assertThat(captor.getValue().getRequestedUnitPrice()).isEqualByComparingTo("42.13");
        assertThat(captor.getValue().getRemoteVisibilityScopeCode()).isEqualTo("STOCKROOM");
        assertThat(captor.getValue().getRemoteVisibilityContainerId()).isEqualTo("C");
        assertThat(captor.getValue().getRemoteIsPubliclyAvailable()).isFalse();
        assertThat(captor.getValue().getMaxAttempts()).isEqualTo(5);
    }

    @Test
    void createListingCreateSyncRequestRejectsDuplicateActiveRequest() {
        MarketplaceListing listing = listing(101, 202, new BigDecimal("42.00"), "DRAFT");
        stubReadyListing(listing, bricklinkDraft(null));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                101,
                "LISTING_CREATE",
                Set.of("PENDING", "CLAIMED")
        )).thenReturn(Set.of(syncRequest(900L, 101, "LISTING_CREATE", "PENDING")));

        assertThatThrownBy(() -> service.createListingCreateSyncRequest(101, MarketplaceListingSyncRequestCreateRequest.builder().build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertThat(e.getBlockers())
                        .extracting(MarketplaceListingReadinessIssue::getCode).contains("ACTIVE_SYNC_REQUEST_ALREADY_EXISTS"));
        verify(marketplaceListingSyncRequestDao, never()).insert(any());
    }

    @Test
    void createListingCreateSyncRequestRejectsListingThatAlreadyHasRemoteInventoryId() {
        MarketplaceListing listing = listing(101, 202, new BigDecimal("42.00"), "DRAFT");
        stubReadyListing(listing, bricklinkDraft(12345));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                101,
                "LISTING_CREATE",
                Set.of("PENDING", "CLAIMED")
        )).thenReturn(Set.of());

        assertThatThrownBy(() -> service.createListingCreateSyncRequest(101, MarketplaceListingSyncRequestCreateRequest.builder().build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertThat(e.getBlockers())
                        .extracting(MarketplaceListingReadinessIssue::getCode).contains("BRICKLINK_REMOTE_INVENTORY_ALREADY_EXISTS"));
        verify(marketplaceListingSyncRequestDao, never()).insert(any());
    }

    @Test
    void findSyncRequestsDelegatesAfterListingExists() {
        MarketplaceListing listing = listing(101, 202, new BigDecimal("42.00"), "DRAFT");
        MarketplaceListingSyncRequest syncRequest = syncRequest(900L, 101, "LISTING_CREATE", "PENDING");
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(listing));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingId(101)).thenReturn(Set.of(syncRequest));

        assertThat(service.findSyncRequestsByMarketplaceListingId(101)).containsExactly(syncRequest);
    }

    @Test
    void findSyncRequestByIdReturnsRequestOrThrows() {
        MarketplaceListingSyncRequest syncRequest = syncRequest(900L, 101, "LISTING_CREATE", "PENDING");
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingSyncRequestId(900L)).thenReturn(Optional.of(syncRequest));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingSyncRequestId(404L)).thenReturn(Optional.empty());

        assertThat(service.findSyncRequestById(900L)).isSameAs(syncRequest);
        assertThatThrownBy(() -> service.findSyncRequestById(404L))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Marketplace listing sync request was not found: 404");
    }

    @Test
    void cancelSyncRequestMarksPendingRequestCancelled() {
        MarketplaceListingSyncRequest syncRequest = syncRequest(900L, 101, "LISTING_CREATE", "PENDING");
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingSyncRequestId(900L)).thenReturn(Optional.of(syncRequest));
        when(marketplaceListingSyncRequestDao.update(syncRequest)).thenReturn(syncRequest);

        MarketplaceListingSyncRequest response = service.cancelSyncRequest(900L,
                MarketplaceListingSyncRequestCancelRequest.builder()
                        .reason("bad draft")
                        .build());

        assertThat(response.getSyncRequestStatusCode()).isEqualTo("CANCELLED");
        assertThat(response.getCompletedAt()).isNotNull();
        assertThat(response.getLastErrorMessage()).isEqualTo("Cancelled from lego-data-service: bad draft");
    }

    @Test
    void cancelSyncRequestRejectsNonPendingRequest() {
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingSyncRequestId(900L))
                .thenReturn(Optional.of(syncRequest(900L, 101, "LISTING_CREATE", "CLAIMED")));

        assertThatThrownBy(() -> service.cancelSyncRequest(900L, null))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Only PENDING marketplace listing sync requests can be cancelled");
    }

    @Test
    void findByMarketplaceListingIdThrowsNotFoundWhenMissing() {
        when(marketplaceListingDao.findByMarketplaceListingId(404)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findByMarketplaceListingId(404))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Marketplace listing was not found: 404");
    }

    @Test
    void createDraftRejectsUnsupportedMarketplace() {
        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("EBAY")
                .unitPrice(new BigDecimal("12.00"))
                .currencyCode("USD")
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e, "UNSUPPORTED_MARKETPLACE",
                "Only BRICKLINK marketplace listing drafts are supported in Phase 4"));
    }

    private void stubCreateInputs(
            ItemInventory inventory,
            Set<ItemInventoryPhoto> photos,
            MarketplaceListing persistedListing,
            BricklinkMarketplaceListing persistedBricklink
    ) {
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(), Set.of(persistedListing));
        when(marketplaceListingDao.insert(any(MarketplaceListing.class))).thenReturn(persistedListing);
        when(bricklinkMarketplaceListingDao.insert(any(BricklinkMarketplaceListing.class))).thenReturn(persistedBricklink);
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(persistedBricklink));
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(photos);
    }

    @Test
    void retitlingAListingThatHasALotQueuesADescriptionUpdate() {
        MarketplaceListing existing = listing(101, 202, new BigDecimal("63.98"), "ACTIVE");
        stubUpdateInputs(inventory("SELLABLE", "AVAILABLE", true), existing, bricklinkDraft(569454187));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                eq(101), eq("DESCRIPTION_UPDATE"), any())).thenReturn(Set.of());

        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder().title("Summer Cottage").build());

        ArgumentCaptor<MarketplaceListingSyncRequest> captor = ArgumentCaptor.forClass(MarketplaceListingSyncRequest.class);
        verify(marketplaceListingSyncRequestDao).insert(captor.capture());
        MarketplaceListingSyncRequest queued = captor.getValue();
        assertThat(queued.getSyncRequestTypeCode()).isEqualTo("DESCRIPTION_UPDATE");
        assertThat(queued.getSyncRequestStatusCode()).isEqualTo("PENDING");
        assertThat(queued.getSyncReasonCode()).isEqualTo("LISTING_TEXT_CHANGED");
        assertThat(queued.getRemoteInventoryId()).isEqualTo("569454187");
        assertThat(queued.getRemoteVisibilityContainerId()).isEqualTo("C");
        assertThat(queued.getRequestedUnitPrice()).isNull();
        assertThat(queued.getPricingDecisionId()).isNull();
    }

    @Test
    void aTextEditQueuesNothingWithoutALotOrWhenTheLotTextDoesNotChange() {
        // No lot yet: the text goes out with LISTING_CREATE.
        MarketplaceListing draft = listing(101, 202, new BigDecimal("10.00"), "DRAFT");
        stubUpdateInputs(inventory("SELLABLE", "AVAILABLE", true), draft, bricklinkDraft(null));
        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder().title("Main Street").build());

        // A lot, but the edit leaves what it shows unchanged: a description already wins over the new title.
        MarketplaceListing described = listing(101, 202, new BigDecimal("10.00"), "ACTIVE");
        described.setTitle("Main Street");
        described.setDescription("Complete with box");
        stubUpdateInputs(inventory("SELLABLE", "AVAILABLE", true), described, bricklinkDraft(12345));
        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder().title("Main Street (6390)").unitPrice(new BigDecimal("12.00")).build());

        verify(marketplaceListingSyncRequestDao, never()).insert(any());
    }

    @Test
    void aPendingDescriptionUpdateAlreadyCoversANewerEdit() {
        MarketplaceListing existing = listing(101, 202, new BigDecimal("63.98"), "ACTIVE");
        stubUpdateInputs(inventory("SELLABLE", "AVAILABLE", true), existing, bricklinkDraft(569454187));
        when(marketplaceListingSyncRequestDao.findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                eq(101), eq("DESCRIPTION_UPDATE"), any())).thenReturn(Set.of(MarketplaceListingSyncRequest.builder()
                .marketplaceListingSyncRequestId(700L).syncRequestStatusCode("PENDING").build()));

        service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder().title("Summer Cottage").build());

        verify(marketplaceListingSyncRequestDao, never()).insert(any());
    }

    @Test
    void theLotDescriptionIsTheListingDescriptionOrElseItsTitle() {
        MarketplaceListing listing = MarketplaceListing.builder().title(" Main Street ").build();
        assertThat(service.lotDescription(listing).text()).isEqualTo("Main Street");
        listing.setDescription(" Complete with box ");
        assertThat(service.lotDescription(listing).text()).isEqualTo("Complete with box");
        assertThat(service.lotDescription(MarketplaceListing.builder().title(" ").build()).present()).isFalse();
    }

    @Test
    void theLotDescriptionCarriesTheAlbumLinkAndTheNoteWhereTheExtendedDescriptionIsWritten() {
        // HOMELAB-82: the same rule lego-data-ingress sends to BrickLink.
        when(externalImageAlbumDao.findByExternalServiceIdAndItemInventoryId(10, 202)).thenReturn(Optional.of(
                ExternalImageAlbum.builder().albumUrl("https://www.flickr.com/photos/u/sets/1/").build()));
        when(itemInventoryPhotoDao.findProcessedCaptionsByItemInventoryId(202)).thenReturn(List.of("Small mark."));
        when(itemInventoryPhotoDao.countProcessedByItemInventoryId(202)).thenReturn(6);
        MarketplaceListing listing = MarketplaceListing.builder().itemInventoryId(202).title("Test Car").build();

        assertThat(service.lotDescription(listing).text())
                .isEqualTo("Test Car. Visit https://www.flickr.com/photos/u/sets/1/ to see 6 photos.");
        properties.setExtendedDescriptionSync(true);
        assertThat(service.lotDescription(listing).text())
                .endsWith(" to see 6 photos. See Extended Description for additional Item Condition notes.");
    }

    @Test
    void anEditThatMakesTheLotDescriptionTooLongIsRefusedAndNothingIsSaved() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing existing = listing(101, 202, new BigDecimal("125.00"), "ACTIVE");
        existing.setTitle("Summer Cottage");
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(existing));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(existing));

        assertThatThrownBy(() -> service.updateDraft(101, MarketplaceListingDraftUpdateRequest.builder()
                .description("x".repeat(250) + " & co").build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> {
                    assertThat(e.getBlockers()).extracting(MarketplaceListingReadinessIssue::getCode)
                            .containsExactly("BRICKLINK_DESCRIPTION_TOO_LONG");
                    assertThat(e.getBlockers().get(0).getMessage()).contains("259 characters").contains("allows 255");
                });
        verify(marketplaceListingDao, never()).update(any());
        verify(marketplaceListingSyncRequestDao, never()).insert(any());
    }

    private void stubUpdateInputs(ItemInventory inventory, MarketplaceListing existing, BricklinkMarketplaceListing stored) {
        when(marketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(existing));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(marketplaceListingDao.findByItemInventoryId(202)).thenReturn(Set.of(existing));
        when(marketplaceListingDao.update(existing)).thenReturn(existing);
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(101)).thenReturn(Optional.of(stored));
        when(bricklinkMarketplaceListingDao.update(any(BricklinkMarketplaceListing.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(itemInventoryPhotoDao.findByItemInventoryId(202)).thenReturn(Set.of());
    }

    private void stubReadyListing(MarketplaceListing listing, BricklinkMarketplaceListing bricklinkListing) {
        when(marketplaceListingDao.findByMarketplaceListingId(listing.getMarketplaceListingId())).thenReturn(Optional.of(listing));
        when(itemInventoryDao.findByItemInventoryId(listing.getItemInventoryId())).thenReturn(Optional.of(inventory("SELLABLE", "AVAILABLE", true)));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(listing.getItemInventoryId())).thenReturn(Set.of(primaryBricklinkCatalogLink()));
        when(marketplaceListingDao.findByItemInventoryId(listing.getItemInventoryId())).thenReturn(Set.of(listing));
        when(bricklinkMarketplaceListingDao.findByMarketplaceListingId(listing.getMarketplaceListingId())).thenReturn(Optional.of(bricklinkListing));
        when(itemInventoryPhotoDao.findByItemInventoryId(listing.getItemInventoryId())).thenReturn(Set.of());
    }

    private ItemInventory inventory(String saleIntentCode, String inventoryStateCode, boolean active) {
        ItemInventory inventory = new ItemInventory();
        inventory.setItemInventoryId(202);
        inventory.setSaleIntentCode(saleIntentCode);
        inventory.setInventoryStateCode(inventoryStateCode);
        inventory.setActive(active);
        return inventory;
    }

    private ExternalService bricklinkService() {
        ExternalService service = new ExternalService();
        service.setExternalServiceId(2);
        service.setServiceCode("BRICKLINK");
        return service;
    }

    private MarketplaceListing listing(Integer marketplaceListingId, Integer itemInventoryId, BigDecimal unitPrice, String status) {
        return MarketplaceListing.builder()
                .marketplaceListingId(marketplaceListingId)
                .itemInventoryId(itemInventoryId)
                .listingExternalServiceId(2)
                .externalCatalogItemId(303)
                .listingStatusCode(status)
                .unitPrice(unitPrice)
                .currencyCode("USD")
                .build();
    }

    private BricklinkMarketplaceListing bricklinkDraft(Integer bricklinkInventoryId) {
        return BricklinkMarketplaceListing.builder()
                .marketplaceListingId(101)
                .bricklinkInventoryId(bricklinkInventoryId)
                .isStockRoom(true)
                .stockRoomId("C")
                .build();
    }

    private MarketplaceListingSyncRequest syncRequest(
            Long marketplaceListingSyncRequestId,
            Integer marketplaceListingId,
            String syncRequestTypeCode,
            String syncRequestStatusCode
    ) {
        return MarketplaceListingSyncRequest.builder()
                .marketplaceListingSyncRequestId(marketplaceListingSyncRequestId)
                .marketplaceListingId(marketplaceListingId)
                .listingExternalServiceId(2)
                .syncRequestTypeCode(syncRequestTypeCode)
                .syncRequestStatusCode(syncRequestStatusCode)
                .syncReasonCode("MANUAL_LISTING_CREATE")
                .requestedUnitPrice(new BigDecimal("42.00"))
                .currencyCode("USD")
                .environmentCode("sandbox")
                .build();
    }

    private ItemInventoryExternalCatalogItem primaryBricklinkCatalogLink() {
        return ItemInventoryExternalCatalogItem.builder()
                .itemInventoryId(202)
                .externalCatalogItemId(303)
                .primary(true)
                .externalCatalogItem(ExternalCatalogItem.builder()
                        .externalCatalogItemId(303)
                        .externalServiceId(2)
                        .externalItemKey("6390-1")
                        .itemName("Main Street")
                        .itemTypeCode("S")
                        .build())
                .build();
    }

    @Test
    void createDraftDefaultsTheTitleToTheCatalogItemName() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), new BigDecimal("10.00"), "DRAFT");
        stubCreateInputs(inventory, Set.of(), persistedListing, bricklinkDraft(null));

        // The lower-environment seeder sends no title.
        service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .currencyCode("USD")
                .build());

        ArgumentCaptor<MarketplaceListing> listingCaptor = ArgumentCaptor.forClass(MarketplaceListing.class);
        verify(marketplaceListingDao).insert(listingCaptor.capture());
        assertThat(listingCaptor.getValue().getTitle()).isEqualTo("Main Street");
    }

    @Test
    void createDraftKeepsAnExplicitTitle() {
        ItemInventory inventory = inventory("SELLABLE", "AVAILABLE", true);
        MarketplaceListing persistedListing = listing(101, inventory.getItemInventoryId(), new BigDecimal("10.00"), "DRAFT");
        stubCreateInputs(inventory, Set.of(), persistedListing, bricklinkDraft(null));

        service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .currencyCode("USD")
                .title("Main Street, complete with box")
                .build());

        ArgumentCaptor<MarketplaceListing> listingCaptor = ArgumentCaptor.forClass(MarketplaceListing.class);
        verify(marketplaceListingDao).insert(listingCaptor.capture());
        assertThat(listingCaptor.getValue().getTitle()).isEqualTo("Main Street, complete with box");
    }

    @Test
    void draftTitleIsNullWhenNeitherRequestNorCatalogHasOne() {
        ItemInventoryExternalCatalogItem link = ItemInventoryExternalCatalogItem.builder()
                .externalCatalogItem(ExternalCatalogItem.builder().itemName("  ").build())
                .build();

        assertThat(MarketplaceListingServiceImpl.draftTitle(" ", link)).isNull();
        assertThat(MarketplaceListingServiceImpl.draftTitle(null, ItemInventoryExternalCatalogItem.builder().build())).isNull();
    }

    @Test
    void createDraftIsRefusedForAnItemBricklinkNoLongerLists() {
        ItemInventoryExternalCatalogItem ferry = primaryBricklinkCatalogLink();
        ferry.getExternalCatalogItem().setExternalItemKey("ferry");
        ferry.getExternalCatalogItem().setItemName("Wooden Car Ferry");
        ferry.getExternalCatalogItem().setItemTypeCode("G");
        ferry.getExternalCatalogItem().setNoLongerListed(true);
        when(externalServiceDao.findByServiceCode("BRICKLINK")).thenReturn(Optional.of(bricklinkService()));
        when(itemInventoryDao.findByItemInventoryId(202)).thenReturn(Optional.of(inventory("SELLABLE", "AVAILABLE", true)));
        when(itemInventoryExternalCatalogItemDao.findByItemInventoryId(202)).thenReturn(Set.of(ferry));

        assertThatThrownBy(() -> service.createDraft(MarketplaceListingDraftCreateRequest.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .unitPrice(new BigDecimal("365.50"))
                .currencyCode("USD")
                .build()))
                .isInstanceOfSatisfying(MarketplaceListingBlockedException.class, e -> assertOnlyBlocker(e,
                        "BRICKLINK_ITEM_NO_LONGER_LISTED",
                        "BrickLink no longer lists item ferry (Wooden Car Ferry): it was renumbered or removed. "
                                + "Replace the item's catalog link with the current BrickLink item."));
        verify(marketplaceListingDao, never()).insert(any());
    }

    /** The refusal names exactly one blocker, with this code and message. */
    private static void assertOnlyBlocker(MarketplaceListingBlockedException e, String code, String message) {
        assertThat(e.getBlockers()).hasSize(1);
        assertThat(e.getBlockers().get(0).getCode()).isEqualTo(code);
        assertThat(e.getBlockers().get(0).getSeverity()).isEqualTo("BLOCKER");
        assertThat(e.getBlockers().get(0).getMessage()).isEqualTo(message);
    }
}
