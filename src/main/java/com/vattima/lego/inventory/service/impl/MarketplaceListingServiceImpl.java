package com.vattima.lego.inventory.service.impl;

import com.vattima.lego.inventory.service.api.MarketplaceListingService;
import com.vattima.lego.inventory.service.config.MarketplaceListingDraftProperties;
import com.vattima.lego.inventory.service.dto.BricklinkListingDraftRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingDraftCreateRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingDraftResponse;
import com.vattima.lego.inventory.service.dto.MarketplaceListingDraftUpdateRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessIssue;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessResponse;
import com.vattima.lego.inventory.service.dto.MarketplaceListingSyncRequestCancelRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingSyncRequestCreateRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingSyncRequestPreviewResponse;
import com.vattima.lego.inventory.service.exception.MarketplaceListingBlockedException;
import com.vattima.lego.inventory.service.exception.NotFoundException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import com.vattima.lego.inventory.service.validation.MarketplaceListingDraftBusinessValidator;
import io.legohunter.data.bricklink.BricklinkInventoryColorPolicy;
import io.legohunter.data.bricklink.BricklinkLotText;
import io.legohunter.data.dao.BricklinkLotTextSource;
import io.legohunter.data.dao.BricklinkMarketplaceListingDao;
import io.legohunter.data.dao.ExternalServiceDao;
import io.legohunter.data.dao.ItemInventoryDao;
import io.legohunter.data.dao.ItemInventoryExternalCatalogItemDao;
import io.legohunter.data.dao.ItemInventoryPhotoDao;
import io.legohunter.data.dao.MarketplaceListingDao;
import io.legohunter.data.dao.MarketplaceListingSyncRequestDao;
import io.legohunter.data.dto.BricklinkMarketplaceListing;
import io.legohunter.data.dto.ExternalService;
import io.legohunter.data.dto.ItemInventory;
import io.legohunter.data.dto.ItemInventoryExternalCatalogItem;
import io.legohunter.data.dto.MarketplaceListingSyncRequest;
import io.legohunter.data.dto.MarketplaceListing;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static io.legohunter.data.dto.ExternalService.Service.BRICKLINK;

@Slf4j
@Component
@RequiredArgsConstructor
public class MarketplaceListingServiceImpl implements MarketplaceListingService {
    private static final String LISTING_STATUS_DRAFT = "DRAFT";
    private static final String LISTING_STATUS_REMOVED = "REMOVED";
    private static final String SYNC_REQUEST_TYPE_LISTING_CREATE = "LISTING_CREATE";
    private static final String SYNC_REQUEST_STATUS_PENDING = "PENDING";
    private static final String SYNC_REQUEST_STATUS_CLAIMED = "CLAIMED";
    /** Sent by lego-data-ingress's marketplace sync: push the listing's text to its lot's Description (HOMELAB-80). */
    static final String SYNC_REQUEST_TYPE_DESCRIPTION_UPDATE = "DESCRIPTION_UPDATE";
    static final String SYNC_REASON_LISTING_TEXT_CHANGED = "LISTING_TEXT_CHANGED";
    private static final String SYNC_REQUEST_STATUS_CANCELLED = "CANCELLED";
    private static final String SYNC_REASON_MANUAL_LISTING_CREATE = "MANUAL_LISTING_CREATE";
    private static final String CREATED_BY_SERVICE = "LegoDataServiceMarketplaceListingSyncRequest";
    private static final String REMOTE_SCOPE_PUBLIC = "PUBLIC";
    static final String DRAFT_NOT_CREATED = "Marketplace listing draft was not created";
    static final String DRAFT_NOT_UPDATED = "Marketplace listing draft was not updated";
    static final String NOT_READY_FOR_LISTING_CREATE = "Marketplace listing is not ready for LISTING_CREATE sync";
    static final String MARKETPLACE_NOT_SUPPORTED = "Marketplace is not supported";
    private static final String REMOTE_SCOPE_STOCKROOM = "STOCKROOM";

    private final BricklinkMarketplaceListingDao bricklinkMarketplaceListingDao;
    private final ExternalServiceDao externalServiceDao;
    private final ItemInventoryDao itemInventoryDao;
    private final ItemInventoryExternalCatalogItemDao itemInventoryExternalCatalogItemDao;
    private final ItemInventoryPhotoDao itemInventoryPhotoDao;
    private final MarketplaceListingDao marketplaceListingDao;
    private final MarketplaceListingSyncRequestDao marketplaceListingSyncRequestDao;
    private final MarketplaceListingDraftBusinessValidator validator;
    private final MarketplaceListingDraftProperties properties;
    private final BricklinkLotTextSource lotTextSource;

    @Override
    @Transactional
    public MarketplaceListingDraftResponse createDraft(MarketplaceListingDraftCreateRequest request) {
        String marketplaceCode = requireSupportedMarketplace(request.getMarketplaceCode());
        ExternalService marketplace = requireExternalService(marketplaceCode);
        ItemInventory itemInventory = requireInventory(request.getItemInventoryId());
        if (Boolean.TRUE.equals(request.getUpdateSaleIntentToSellable())
                && !MarketplaceListingDraftBusinessValidator.SALE_INTENT_SELLABLE.equals(itemInventory.getSaleIntentCode())) {
            itemInventoryDao.updateSaleIntent(
                    itemInventory.getItemInventoryId(),
                    MarketplaceListingDraftBusinessValidator.SALE_INTENT_SELLABLE,
                    null,
                    request.getSaleIntentNote()
            );
            itemInventory.setSaleIntentCode(MarketplaceListingDraftBusinessValidator.SALE_INTENT_SELLABLE);
        }

        Set<ItemInventoryExternalCatalogItem> catalogLinks = itemInventoryExternalCatalogItemDao
                .findByItemInventoryId(itemInventory.getItemInventoryId());
        // Every failing check is reported at once, as a blocker with its own code (a refusal answers 400).
        List<MarketplaceListingReadinessIssue> blockers = new ArrayList<>();
        Optional<ItemInventoryExternalCatalogItem> requestedLink = validator
                .findBricklinkCatalogLink(catalogLinks, request.getExternalCatalogItemId());
        if (requestedLink.isEmpty()) {
            blockers.add(noBricklinkLinkForDraft(catalogLinks, request.getExternalCatalogItemId()));
        }
        if (validator.hasBricklinkCatalogLink(catalogLinks)) {
            // An item BrickLink does not list reports only that, as its readiness does.
            blockers.addAll(draftPreconditionBlockers(itemInventory, marketplace, null));
        }
        if (requestedLink.isEmpty()) {
            throw new MarketplaceListingBlockedException(DRAFT_NOT_CREATED, blockers);
        }
        ItemInventoryExternalCatalogItem catalogLink = requestedLink.get();

        MarketplaceListing listing = MarketplaceListing.builder()
                .itemInventoryId(itemInventory.getItemInventoryId())
                .listingExternalServiceId(marketplace.getExternalServiceId())
                .externalCatalogItemId(catalogLink.getExternalCatalogItemId())
                .listingStatusCode(LISTING_STATUS_DRAFT)
                .title(draftTitle(request.getTitle(), catalogLink))
                .description(request.getDescription())
                .privateNotes(request.getPrivateNotes())
                .unitPrice(request.getUnitPrice())
                .currencyCode(request.getCurrencyCode())
                .fixedPrice(Boolean.TRUE.equals(request.getFixedPrice()))
                .build();
        lotDescriptionBlocker(listing).ifPresent(blockers::add);
        validator.noLongerListedBlocker(catalogLink).ifPresent(blockers::add);
        colorBlocker(
                catalogLink.getExternalCatalogItem().getItemTypeCode(),
                request.getBricklink() == null ? null : request.getBricklink().getColorId()
        ).ifPresent(blockers::add);
        if (!blockers.isEmpty()) {
            throw new MarketplaceListingBlockedException(DRAFT_NOT_CREATED, blockers);
        }
        MarketplaceListing persistedListing = marketplaceListingDao.insert(listing);
        BricklinkMarketplaceListing persistedBricklink = bricklinkMarketplaceListingDao.insert(
                toBricklinkMarketplaceListing(
                        persistedListing.getMarketplaceListingId(),
                        request.getBricklink(),
                        catalogLink.getExternalCatalogItem().getItemTypeCode()
                )
        );
        return toResponse(persistedListing, persistedBricklink);
    }

    /**
     * The draft's title: the caller's title when given, otherwise the catalog item's name. This is the same
     * rule the legacy listing migration uses, so every listing gets a title (HOMELAB-40). BrickLink shows the
     * title as the lot description when the listing has no description of its own.
     */
    private MarketplaceListingReadinessIssue noBricklinkLinkForDraft(
            Set<ItemInventoryExternalCatalogItem> catalogLinks,
            Integer requestedCatalogItemId
    ) {
        if (!validator.hasBricklinkCatalogLink(catalogLinks)) {
            return blocker(
                    MarketplaceListingDraftBusinessValidator.EXCLUDED_FROM_BRICKLINK,
                    "This item has no BrickLink catalog entry, so it is not sold on BrickLink; no draft is created"
            );
        }
        if (requestedCatalogItemId == null) {
            return blocker(
                    MarketplaceListingDraftBusinessValidator.AMBIGUOUS_BRICKLINK_CATALOG_LINK,
                    MarketplaceListingDraftBusinessValidator.AMBIGUOUS_BRICKLINK_CATALOG_LINK_MESSAGE
            );
        }
        return blocker(
                MarketplaceListingDraftBusinessValidator.BRICKLINK_CATALOG_LINK_NOT_FOUND,
                "Inventory item must have a BrickLink catalog link for the requested draft"
        );
    }

    static String draftTitle(String requestedTitle, ItemInventoryExternalCatalogItem catalogLink) {
        if (requestedTitle != null && !requestedTitle.isBlank()) {
            return requestedTitle;
        }
        String itemName = catalogLink.getExternalCatalogItem() == null
                ? null
                : catalogLink.getExternalCatalogItem().getItemName();
        return itemName == null || itemName.isBlank() ? null : itemName.trim();
    }

    @Override
    public MarketplaceListingDraftResponse findByMarketplaceListingId(Integer marketplaceListingId) {
        MarketplaceListing listing = requireMarketplaceListing(marketplaceListingId);
        return toResponse(listing, bricklinkMarketplaceListingDao.findByMarketplaceListingId(marketplaceListingId).orElse(null));
    }

    @Override
    public Set<MarketplaceListingDraftResponse> findByItemInventoryId(Integer itemInventoryId) {
        requireInventory(itemInventoryId);
        return marketplaceListingDao.findByItemInventoryId(itemInventoryId).stream()
                .map(listing -> toResponse(
                        listing,
                        bricklinkMarketplaceListingDao.findByMarketplaceListingId(listing.getMarketplaceListingId()).orElse(null)
                ))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    @Transactional
    public MarketplaceListingDraftResponse updateDraft(Integer marketplaceListingId, MarketplaceListingDraftUpdateRequest request) {
        MarketplaceListing listing = requireMarketplaceListing(marketplaceListingId);
        requireSupportedMarketplace(serviceCode(listing));
        ItemInventory itemInventory = requireInventory(listing.getItemInventoryId());
        Set<ItemInventoryExternalCatalogItem> catalogLinks = itemInventoryExternalCatalogItemDao
                .findByItemInventoryId(itemInventory.getItemInventoryId());
        String lotDescriptionBefore = lotDescription(listing).text();

        // Every failing check is reported at once, as a blocker with its own code (a refusal answers 400).
        List<MarketplaceListingReadinessIssue> blockers = new ArrayList<>();
        if (request.getExternalCatalogItemId() != null) {
            validator.findBricklinkCatalogLink(catalogLinks, request.getExternalCatalogItemId()).ifPresentOrElse(
                    catalogLink -> listing.setExternalCatalogItemId(catalogLink.getExternalCatalogItemId()),
                    () -> blockers.add(blocker(
                            MarketplaceListingDraftBusinessValidator.BRICKLINK_CATALOG_LINK_NOT_FOUND,
                            "Inventory item must have the requested BrickLink catalog link"
                    ))
            );
        }
        if (request.getListingStatusCode() != null) {
            listing.setListingStatusCode(request.getListingStatusCode());
        }
        if (request.getTitle() != null) {
            listing.setTitle(request.getTitle());
        }
        if (request.getDescription() != null) {
            listing.setDescription(request.getDescription());
        }
        if (request.getPrivateNotes() != null) {
            listing.setPrivateNotes(request.getPrivateNotes());
        }
        if (request.getUnitPrice() != null) {
            listing.setUnitPrice(request.getUnitPrice());
        }
        if (request.getCurrencyCode() != null) {
            listing.setCurrencyCode(request.getCurrencyCode());
        }
        if (request.getFixedPrice() != null) {
            listing.setFixedPrice(request.getFixedPrice());
        }
        blockers.addAll(draftPreconditionBlockers(
                itemInventory,
                requireExternalService(BRICKLINK.getServiceCode()),
                marketplaceListingId
        ));
        lotDescriptionBlocker(listing).ifPresent(blockers::add);
        Optional<BricklinkMarketplaceListing> existingBricklink = bricklinkMarketplaceListingDao.findByMarketplaceListingId(marketplaceListingId);
        Optional<ItemInventoryExternalCatalogItem> selectedLink = selectedCatalogLink(catalogLinks, listing.getExternalCatalogItemId());
        if (selectedLink.isEmpty()) {
            blockers.add(blocker(
                    MarketplaceListingDraftBusinessValidator.BRICKLINK_CATALOG_LINK_NOT_FOUND,
                    "Marketplace listing must have its selected BrickLink catalog link"
            ));
        } else {
            if (!validator.isOnBricklink(listing)) {
                validator.noLongerListedBlocker(selectedLink.get()).ifPresent(blockers::add);
            }
            Integer requestedColorId = request.getBricklink() == null ? null : request.getBricklink().getColorId();
            colorBlocker(
                    selectedLink.get().getExternalCatalogItem().getItemTypeCode(),
                    requestedColorId != null
                            ? requestedColorId
                            : existingBricklink.map(BricklinkMarketplaceListing::getColorId).orElse(null)
            ).ifPresent(blockers::add);
        }
        if (!blockers.isEmpty()) {
            throw new MarketplaceListingBlockedException(DRAFT_NOT_UPDATED, blockers);
        }
        MarketplaceListing persistedListing = marketplaceListingDao.update(listing);

        BricklinkMarketplaceListing bricklink = applyBricklinkUpdate(
                existingBricklink.orElseGet(() -> BricklinkMarketplaceListing.builder()
                        .marketplaceListingId(marketplaceListingId)
                        .build()),
                request.getBricklink(),
                selectedLink.get().getExternalCatalogItem().getItemTypeCode()
        );
        BricklinkMarketplaceListing persistedBricklink = existingBricklink.isPresent()
                ? bricklinkMarketplaceListingDao.update(bricklink)
                : bricklinkMarketplaceListingDao.insert(bricklink);
        queueDescriptionUpdateIfChanged(persistedListing, persistedBricklink, lotDescriptionBefore);
        return toResponse(persistedListing, persistedBricklink);
    }

    /**
     * The text a listing's BrickLink lot shows as its Description: its description, otherwise its title, then the
     * album link and the Extended Description sentence (HOMELAB-82). The one rule in lego-data
     * ({@link io.legohunter.data.bricklink.BricklinkLotText}) that lego-data-ingress also uses to create and update
     * the lot.
     */
    BricklinkLotText.Description lotDescription(MarketplaceListing listing) {
        return lotTextSource.description(listing, properties.isExtendedDescriptionSync());
    }

    /**
     * The owner's rule (HOMELAB-82): a lot Description over BrickLink's 255 characters is never trimmed, it is an
     * error to fix in the listing's description or title.
     */
    private Optional<MarketplaceListingReadinessIssue> lotDescriptionBlocker(MarketplaceListing listing) {
        BricklinkLotText.Description description = lotDescription(listing);
        return description.tooLong()
                ? Optional.of(blocker(
                        MarketplaceListingDraftBusinessValidator.BRICKLINK_DESCRIPTION_TOO_LONG,
                        description.tooLongMessage()
                ))
                : Optional.empty();
    }

    /** The color a BrickLink lot of this item type may not have, as a blocker; empty when the color is fine. */
    private Optional<MarketplaceListingReadinessIssue> colorBlocker(String itemTypeCode, Integer colorId) {
        BricklinkInventoryColorPolicy.Resolution color = BricklinkInventoryColorPolicy.resolve(itemTypeCode, colorId);
        return color.valid() ? Optional.empty() : Optional.of(blocker(color.errorCode(), color.message()));
    }

    /**
     * When an edit changes what the listing's existing lot should show, queues a DESCRIPTION_UPDATE for marketplace
     * sync (HOMELAB-80). A listing without a lot gets its text when the lot is created, so it needs nothing. The
     * request carries no text: sync reads the listing when it runs, so a PENDING one already covers a newer edit.
     */
    private void queueDescriptionUpdateIfChanged(
            MarketplaceListing listing,
            BricklinkMarketplaceListing bricklinkListing,
            String lotDescriptionBefore
    ) {
        String lotDescriptionAfter = lotDescription(listing).text();
        if (bricklinkListing == null || bricklinkListing.getBricklinkInventoryId() == null
                || lotDescriptionAfter == null || Objects.equals(lotDescriptionBefore, lotDescriptionAfter)) {
            return;
        }
        boolean alreadyPending = !marketplaceListingSyncRequestDao
                .findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                        listing.getMarketplaceListingId(),
                        SYNC_REQUEST_TYPE_DESCRIPTION_UPDATE,
                        Set.of(SYNC_REQUEST_STATUS_PENDING)
                ).isEmpty();
        if (alreadyPending) {
            return;
        }
        MarketplaceListingSyncRequest descriptionUpdate = syncRequestCandidate(
                listing,
                MarketplaceListingSyncRequestCreateRequest.builder().syncReasonCode(SYNC_REASON_LISTING_TEXT_CHANGED).build(),
                SYNC_REQUEST_TYPE_DESCRIPTION_UPDATE,
                bricklinkListing
        );
        descriptionUpdate.setRequestedUnitPrice(null);
        marketplaceListingSyncRequestDao.insert(descriptionUpdate);
        log.info("marketplace_listing.description_update_queued marketplaceListingId={} bricklinkInventoryId={}",
                listing.getMarketplaceListingId(), bricklinkListing.getBricklinkInventoryId());
    }

    @Override
    @Transactional
    public MarketplaceListingDraftResponse removeDraft(Integer marketplaceListingId) {
        MarketplaceListing listing = requireMarketplaceListing(marketplaceListingId);
        listing.setListingStatusCode(LISTING_STATUS_REMOVED);
        listing.setEndedAt(ZonedDateTime.now(ZoneOffset.UTC));
        return toResponse(
                marketplaceListingDao.update(listing),
                bricklinkMarketplaceListingDao.findByMarketplaceListingId(marketplaceListingId).orElse(null)
        );
    }

    @Override
    public MarketplaceListingReadinessResponse evaluateReadiness(Integer itemInventoryId, String marketplaceCode) {
        String normalizedMarketplaceCode = marketplaceCode == null
                ? BRICKLINK.getServiceCode()
                : validator.normalizeMarketplaceCode(marketplaceCode);
        ItemInventory itemInventory = requireInventory(itemInventoryId);
        Set<ItemInventoryExternalCatalogItem> catalogLinks = itemInventoryExternalCatalogItemDao.findByItemInventoryId(itemInventoryId);
        Optional<MarketplaceListing> listing = marketplaceListingDao.findByItemInventoryId(itemInventoryId).stream()
                .filter(candidate -> BRICKLINK.getExternalServiceId().equals(candidate.getListingExternalServiceId()))
                .filter(validator::isOpenListing)
                .findFirst();
        Optional<BricklinkMarketplaceListing> bricklinkListing = listing
                .flatMap(candidate -> bricklinkMarketplaceListingDao.findByMarketplaceListingId(candidate.getMarketplaceListingId()));
        List<MarketplaceListingReadinessIssue> blockers = validator.hardBlockers(
                itemInventory,
                normalizedMarketplaceCode,
                catalogLinks,
                listing.orElse(null),
                bricklinkListing.orElse(null),
                properties
        );
        List<MarketplaceListingReadinessIssue> warnings = validator.warnings(
                itemInventory,
                itemInventoryPhotoDao.findByItemInventoryId(itemInventoryId),
                catalogLinks,
                listing.orElse(null)
        );
        return MarketplaceListingReadinessResponse.builder()
                .itemInventoryId(itemInventoryId)
                .marketplaceCode(normalizedMarketplaceCode)
                .readyForMarketplaceSync(blockers.isEmpty())
                .itemInventory(itemInventory)
                .marketplaceListing(listing.orElse(null))
                .bricklinkMarketplaceListing(bricklinkListing.orElse(null))
                .blockers(blockers)
                .warnings(warnings)
                .build();
    }

    @Override
    public MarketplaceListingSyncRequestPreviewResponse previewListingCreateSyncRequest(Integer marketplaceListingId) {
        MarketplaceListing listing = requireMarketplaceListing(marketplaceListingId);
        return syncRequestPreview(listing, requestOrDefault(null), null);
    }

    @Override
    @Transactional
    public MarketplaceListingSyncRequestPreviewResponse createListingCreateSyncRequest(
            Integer marketplaceListingId,
            MarketplaceListingSyncRequestCreateRequest request
    ) {
        MarketplaceListing listing = requireMarketplaceListing(marketplaceListingId);
        MarketplaceListingSyncRequestCreateRequest effectiveRequest = requestOrDefault(request);
        MarketplaceListingSyncRequestPreviewResponse preview = syncRequestPreview(listing, effectiveRequest, null);
        if (!preview.isReadyForSyncRequest()) {
            throw new MarketplaceListingBlockedException(NOT_READY_FOR_LISTING_CREATE, preview.getBlockers());
        }
        MarketplaceListingSyncRequest inserted = marketplaceListingSyncRequestDao.insert(preview.getSyncRequestCandidate());
        return syncRequestPreview(listing, effectiveRequest, inserted);
    }

    @Override
    public Set<MarketplaceListingSyncRequest> findSyncRequestsByMarketplaceListingId(Integer marketplaceListingId) {
        requireMarketplaceListing(marketplaceListingId);
        return marketplaceListingSyncRequestDao.findByMarketplaceListingId(marketplaceListingId);
    }

    @Override
    public MarketplaceListingSyncRequest findSyncRequestById(Long marketplaceListingSyncRequestId) {
        return requireSyncRequest(marketplaceListingSyncRequestId);
    }

    @Override
    @Transactional
    public MarketplaceListingSyncRequest cancelSyncRequest(
            Long marketplaceListingSyncRequestId,
            MarketplaceListingSyncRequestCancelRequest request
    ) {
        MarketplaceListingSyncRequest syncRequest = requireSyncRequest(marketplaceListingSyncRequestId);
        if (!SYNC_REQUEST_STATUS_PENDING.equals(syncRequest.getSyncRequestStatusCode())) {
            throw new ValidationException("Only PENDING marketplace listing sync requests can be cancelled");
        }
        syncRequest.setSyncRequestStatusCode(SYNC_REQUEST_STATUS_CANCELLED);
        syncRequest.setClaimedAt(null);
        syncRequest.setCompletedAt(ZonedDateTime.now(ZoneOffset.UTC));
        syncRequest.setLastErrorMessage(cancelReason(request));
        return marketplaceListingSyncRequestDao.update(syncRequest);
    }

    private MarketplaceListingSyncRequestPreviewResponse syncRequestPreview(
            MarketplaceListing listing,
            MarketplaceListingSyncRequestCreateRequest request,
            MarketplaceListingSyncRequest insertedSyncRequest
    ) {
        String syncRequestTypeCode = normalizeSyncRequestTypeCode(request.getSyncRequestTypeCode());
        String marketplaceCode = requireSupportedMarketplace(serviceCode(listing));
        MarketplaceListingReadinessResponse readiness = evaluateReadiness(listing.getItemInventoryId(), marketplaceCode);
        Optional<BricklinkMarketplaceListing> bricklinkListing = bricklinkMarketplaceListingDao
                .findByMarketplaceListingId(listing.getMarketplaceListingId());
        Set<MarketplaceListingSyncRequest> activeRequests = marketplaceListingSyncRequestDao
                .findByMarketplaceListingIdAndSyncRequestTypeCodeAndSyncRequestStatusCodes(
                        listing.getMarketplaceListingId(),
                        syncRequestTypeCode,
                        Set.of(SYNC_REQUEST_STATUS_PENDING, SYNC_REQUEST_STATUS_CLAIMED)
                );
        List<MarketplaceListingReadinessIssue> blockers = new ArrayList<>(readiness.getBlockers());
        if (!SYNC_REQUEST_TYPE_LISTING_CREATE.equals(syncRequestTypeCode)) {
            blockers.add(blocker(
                    "UNSUPPORTED_SYNC_REQUEST_TYPE",
                    "Only LISTING_CREATE marketplace listing sync requests are supported by lego-data-service in Phase 4"
            ));
        }
        bricklinkListing.map(BricklinkMarketplaceListing::getBricklinkInventoryId)
                .ifPresent(remoteInventoryId -> blockers.add(blocker(
                        "BRICKLINK_REMOTE_INVENTORY_ALREADY_EXISTS",
                        "LISTING_CREATE is only valid for local drafts that do not already have a BrickLink inventory id"
                )));
        BricklinkLotText.Description lotDescription = lotDescription(listing);
        if (lotDescription.tooLong()) {
            blockers.add(blocker(
                    MarketplaceListingDraftBusinessValidator.BRICKLINK_DESCRIPTION_TOO_LONG,
                    lotDescription.tooLongMessage()
            ));
        }
        if (!activeRequests.isEmpty() && insertedSyncRequest == null) {
            blockers.add(blocker(
                    "ACTIVE_SYNC_REQUEST_ALREADY_EXISTS",
                    "Marketplace listing already has an active LISTING_CREATE sync request"
            ));
        }
        return MarketplaceListingSyncRequestPreviewResponse.builder()
                .marketplaceListingId(listing.getMarketplaceListingId())
                .syncRequestTypeCode(syncRequestTypeCode)
                .readyForSyncRequest(blockers.isEmpty())
                .syncRequest(insertedSyncRequest)
                .syncRequestCandidate(syncRequestCandidate(listing, request, syncRequestTypeCode, bricklinkListing.orElse(null)))
                .readiness(readiness)
                .activeSyncRequests(activeRequests)
                .blockers(blockers)
                .warnings(readiness.getWarnings())
                .build();
    }

    private MarketplaceListingSyncRequest syncRequestCandidate(
            MarketplaceListing listing,
            MarketplaceListingSyncRequestCreateRequest request,
            String syncRequestTypeCode,
            BricklinkMarketplaceListing bricklinkListing
    ) {
        boolean production = properties.isProduction();
        return MarketplaceListingSyncRequest.builder()
                .marketplaceListingId(listing.getMarketplaceListingId())
                .listingExternalServiceId(listing.getListingExternalServiceId())
                .syncRequestTypeCode(syncRequestTypeCode)
                .syncRequestStatusCode(SYNC_REQUEST_STATUS_PENDING)
                .syncReasonCode(syncReasonCode(request.getSyncReasonCode()))
                .requestedUnitPrice(money(listing.getUnitPrice()))
                .currencyCode(listing.getCurrencyCode())
                .remoteInventoryId(bricklinkListing == null || bricklinkListing.getBricklinkInventoryId() == null
                        ? null
                        : String.valueOf(bricklinkListing.getBricklinkInventoryId()))
                .remoteVisibilityScopeCode(production ? REMOTE_SCOPE_PUBLIC : REMOTE_SCOPE_STOCKROOM)
                .remoteVisibilityContainerId(production ? null : properties.getNonProdBricklinkStockroomId())
                .remoteIsPubliclyAvailable(production)
                .environmentCode(properties.getEnvironmentCode())
                .createdByJobName(CREATED_BY_SERVICE)
                .attemptCount(0)
                .maxAttempts(request.getMaxAttempts() == null ? 3 : request.getMaxAttempts())
                .nextAttemptAt(ZonedDateTime.now(ZoneOffset.UTC))
                .build();
    }

    private List<MarketplaceListingReadinessIssue> draftPreconditionBlockers(
            ItemInventory itemInventory,
            ExternalService marketplace,
            Integer currentMarketplaceListingId
    ) {
        List<MarketplaceListingReadinessIssue> blockers = new ArrayList<>();
        if (!Boolean.TRUE.equals(itemInventory.getActive())) {
            blockers.add(blocker(
                    MarketplaceListingDraftBusinessValidator.INVENTORY_INACTIVE,
                    "Inventory item must be active before creating a marketplace listing draft"
            ));
        }
        if (!MarketplaceListingDraftBusinessValidator.SALE_INTENT_SELLABLE.equals(itemInventory.getSaleIntentCode())) {
            blockers.add(blocker(
                    MarketplaceListingDraftBusinessValidator.INVENTORY_NOT_SELLABLE,
                    "Inventory item must have saleIntentCode SELLABLE before creating a marketplace listing draft"
            ));
        }
        if (!MarketplaceListingDraftBusinessValidator.INVENTORY_STATE_AVAILABLE.equals(itemInventory.getInventoryStateCode())) {
            blockers.add(blocker(
                    MarketplaceListingDraftBusinessValidator.INVENTORY_NOT_AVAILABLE,
                    "Inventory item must have inventoryStateCode AVAILABLE before creating a marketplace listing draft"
            ));
        }
        if (validator.hasOpenListingForMarketplace(
                marketplaceListingDao.findByItemInventoryId(itemInventory.getItemInventoryId()),
                marketplace.getExternalServiceId(),
                currentMarketplaceListingId
        )) {
            blockers.add(blocker(
                    MarketplaceListingDraftBusinessValidator.OPEN_MARKETPLACE_LISTING_ALREADY_EXISTS,
                    "Inventory item already has an open marketplace listing for " + marketplace.getServiceCode()
            ));
        }
        return blockers;
    }

    private MarketplaceListingDraftResponse toResponse(
            MarketplaceListing listing,
            BricklinkMarketplaceListing bricklinkMarketplaceListing
    ) {
        return MarketplaceListingDraftResponse.builder()
                .marketplaceListing(listing)
                .bricklinkMarketplaceListing(bricklinkMarketplaceListing)
                .readiness(evaluateReadiness(listing.getItemInventoryId(), serviceCode(listing)))
                .build();
    }

    private BricklinkMarketplaceListing toBricklinkMarketplaceListing(
            Integer marketplaceListingId,
            BricklinkListingDraftRequest request,
            String itemTypeCode
    ) {
        return applyBricklinkUpdate(
                BricklinkMarketplaceListing.builder()
                        .marketplaceListingId(marketplaceListingId)
                        .build(),
                request,
                itemTypeCode
        );
    }

    /**
     * Applies the BrickLink draft fields a request supplies onto {@code listing}. Only fields present
     * in the request change, so a PATCH that leaves a field out keeps its stored value. The two flags
     * the table requires ({@code is_retain}, {@code is_stock_room}) default to {@code false} when
     * neither the request nor the stored row provides them; non-production then forces stockroom.
     * The remote safety status is set to {@code NOT_VERIFIED} only on a row that has none, so an
     * edit never discards the result lego-data-ingress recorded for the BrickLink lot.
     */
    private BricklinkMarketplaceListing applyBricklinkUpdate(
            BricklinkMarketplaceListing listing,
            BricklinkListingDraftRequest request,
            String itemTypeCode
    ) {
        if (request != null) {
            setIfPresent(request.getColorId(), listing::setColorId);
            setIfPresent(request.getColorName(), listing::setColorName);
            setIfPresent(request.getBulk(), listing::setBulk);
            setIfPresent(request.getIsRetain(), listing::setIsRetain);
            setIfPresent(request.getIsStockRoom(), listing::setIsStockRoom);
            setIfPresent(request.getStockRoomId(), listing::setStockRoomId);
            setIfPresent(request.getSaleRate(), listing::setSaleRate);
            setIfPresent(request.getTierQuantity1(), listing::setTierQuantity1);
            setIfPresent(request.getTierPrice1(), listing::setTierPrice1);
            setIfPresent(request.getTierQuantity2(), listing::setTierQuantity2);
            setIfPresent(request.getTierPrice2(), listing::setTierPrice2);
            setIfPresent(request.getTierQuantity3(), listing::setTierQuantity3);
            setIfPresent(request.getTierPrice3(), listing::setTierPrice3);
            setIfPresent(request.getMyWeight(), listing::setMyWeight);
            setIfPresent(request.getRemarks(), listing::setRemarks);
        }
        if (listing.getIsRetain() == null) {
            listing.setIsRetain(false);
        }
        if (listing.getIsStockRoom() == null) {
            listing.setIsStockRoom(false);
        }
        BricklinkInventoryColorPolicy.Resolution color = BricklinkInventoryColorPolicy.resolve(
                itemTypeCode,
                listing.getColorId()
        );
        if (!color.valid()) {
            // The callers check the color before they write anything; this only guards a new caller.
            throw new MarketplaceListingBlockedException(
                    DRAFT_NOT_UPDATED,
                    List.of(blocker(color.errorCode(), color.message()))
            );
        }
        listing.setColorId(color.effectiveColorId());
        if (!properties.isProduction()) {
            // Lower environments share the real BrickLink account; drafts must stay stockroom-only
            // until a future sync layer revalidates them.
            listing.setIsStockRoom(true);
            listing.setStockRoomId(properties.getNonProdBricklinkStockroomId());
            listing.setEnvironmentCode(properties.getEnvironmentCode());
            // Only lego-data-ingress checks the remote lot. Fill the placeholder for a row it has
            // never checked, but keep a status it recorded (VERIFIED or a block reason): a local
            // edit changes nothing on BrickLink, and the next sync attempt records a fresh result.
            if (listing.getLastRemoteSafetyStatusCode() == null) {
                listing.setLastRemoteSafetyStatusCode("NOT_VERIFIED");
                listing.setLastRemoteSafetyMessage("Local draft only; remote BrickLink inventory has not been created or verified");
            }
        }
        return listing;
    }

    private static <T> void setIfPresent(T value, Consumer<T> setter) {
        if (value != null) {
            setter.accept(value);
        }
    }

    private Optional<ItemInventoryExternalCatalogItem> selectedCatalogLink(
            Set<ItemInventoryExternalCatalogItem> catalogLinks,
            Integer externalCatalogItemId
    ) {
        return catalogLinks.stream()
                .filter(link -> Objects.equals(externalCatalogItemId, link.getExternalCatalogItemId()))
                .filter(link -> link.getExternalCatalogItem() != null)
                .findFirst();
    }

    private ItemInventory requireInventory(Integer itemInventoryId) {
        return itemInventoryDao.findByItemInventoryId(itemInventoryId)
                .orElseThrow(() -> new NotFoundException("Item inventory was not found: " + itemInventoryId));
    }

    private MarketplaceListing requireMarketplaceListing(Integer marketplaceListingId) {
        return marketplaceListingDao.findByMarketplaceListingId(marketplaceListingId)
                .orElseThrow(() -> new NotFoundException("Marketplace listing was not found: " + marketplaceListingId));
    }

    private MarketplaceListingSyncRequest requireSyncRequest(Long marketplaceListingSyncRequestId) {
        return marketplaceListingSyncRequestDao.findByMarketplaceListingSyncRequestId(marketplaceListingSyncRequestId)
                .orElseThrow(() -> new NotFoundException("Marketplace listing sync request was not found: " + marketplaceListingSyncRequestId));
    }

    private ExternalService requireExternalService(String marketplaceCode) {
        return externalServiceDao.findByServiceCode(marketplaceCode)
                .orElseThrow(() -> new ValidationException("Marketplace external service was not found: " + marketplaceCode));
    }

    private String requireSupportedMarketplace(String marketplaceCode) {
        String normalizedMarketplaceCode = validator.normalizeMarketplaceCode(marketplaceCode);
        if (!BRICKLINK.getServiceCode().equals(normalizedMarketplaceCode)) {
            throw new MarketplaceListingBlockedException(MARKETPLACE_NOT_SUPPORTED, List.of(blocker(
                    MarketplaceListingDraftBusinessValidator.UNSUPPORTED_MARKETPLACE,
                    MarketplaceListingDraftBusinessValidator.UNSUPPORTED_MARKETPLACE_MESSAGE
            )));
        }
        return normalizedMarketplaceCode;
    }

    private MarketplaceListingSyncRequestCreateRequest requestOrDefault(MarketplaceListingSyncRequestCreateRequest request) {
        return request == null ? MarketplaceListingSyncRequestCreateRequest.builder().build() : request;
    }

    private String normalizeSyncRequestTypeCode(String syncRequestTypeCode) {
        if (syncRequestTypeCode == null || syncRequestTypeCode.isBlank()) {
            return SYNC_REQUEST_TYPE_LISTING_CREATE;
        }
        return syncRequestTypeCode.trim().toUpperCase();
    }

    private String syncReasonCode(String syncReasonCode) {
        if (syncReasonCode == null || syncReasonCode.isBlank()) {
            return SYNC_REASON_MANUAL_LISTING_CREATE;
        }
        return syncReasonCode.trim().toUpperCase();
    }

    private String cancelReason(MarketplaceListingSyncRequestCancelRequest request) {
        if (request == null || request.getReason() == null || request.getReason().isBlank()) {
            return "Cancelled from lego-data-service";
        }
        return "Cancelled from lego-data-service: " + request.getReason().trim();
    }

    private BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private MarketplaceListingReadinessIssue blocker(String code, String message) {
        return MarketplaceListingReadinessIssue.builder()
                .code(code)
                .severity(MarketplaceListingDraftBusinessValidator.SEVERITY_BLOCKER)
                .message(message)
                .build();
    }

    private String serviceCode(MarketplaceListing listing) {
        if (BRICKLINK.getExternalServiceId().equals(listing.getListingExternalServiceId())) {
            return BRICKLINK.getServiceCode();
        }
        return String.valueOf(listing.getListingExternalServiceId());
    }
}
