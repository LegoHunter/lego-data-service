package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.dto.ItemInventoryRequest;
import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.AmbiguousCatalogItemException;
import io.legohunter.data.dao.ExternalCatalogItemDao;
import io.legohunter.data.dao.LegoWoodenToyCatalogDao;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.ExternalService;
import io.legohunter.data.dto.LegoWoodenToyCatalogEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import static io.legohunter.data.dto.ExternalService.Service.BRICKLINK;

/**
 * Finds the catalog entries an intake request names for one item.
 *
 * <p>An owned item is identified by one catalog entry, which becomes its primary catalog link. The
 * request names it by catalog and key ({@code catalogServiceCode} plus {@code itemNumber}) or by
 * {@code externalCatalogItemId}. A request without a catalog means BrickLink, as every request did
 * before items could be identified by another catalog.
 *
 * <p>A toy identified by a wooden toys catalog entry may also name the BrickLink item of the same toy.
 * That one becomes a secondary link.
 *
 * <p>A catalog item is identified by catalog, item type and key. BrickLink numbers each item type on its
 * own, so set {@code 918-1} and gear item {@code 918-1} are different items. A number that only one item
 * type uses needs no type. A number that several share is refused unless the request names the type
 * ({@code itemTypeCode}, {@code secondaryBricklinkItemTypeCode}); nothing here prefers one type.
 *
 * <p>Which catalogs can identify an owned item is decided by
 * {@link ExternalService.Service#identifiesOwnedItems()}, which photo intake reads as well.
 *
 * <p>Nothing is written here, so a request can be checked in full before the first insert.
 */
@Component
@RequiredArgsConstructor
public class CatalogIdentityResolver {
    private static final int SUGGESTION_LIMIT = 10;

    private final ExternalCatalogItemDao externalCatalogItemDao;
    private final LegoWoodenToyCatalogDao legoWoodenToyCatalogDao;

    /**
     * What identifies one item: the entry that becomes its primary link, and the BrickLink item that
     * becomes a secondary link, or null when the request names none.
     */
    public record CatalogIdentity(ExternalCatalogItem primary, ExternalCatalogItem secondaryBricklink) {
    }

    public CatalogIdentity resolve(ItemInventoryRequest item) {
        ExternalCatalogItem primary = item.getExternalCatalogItemId() != null
                ? resolveById(item)
                : resolveByKey(item);
        ExternalCatalogItem secondaryBricklink = resolveSecondaryBricklink(item, primary);
        requireStillListed(primary);
        if (secondaryBricklink != null) {
            requireStillListed(secondaryBricklink);
        }
        return new CatalogIdentity(primary, secondaryBricklink);
    }

    /**
     * A catalog item its service no longer lists (renumbered or removed) stays in the catalog for the links
     * that already point at it, and is refused for a new one.
     */
    private static void requireStillListed(ExternalCatalogItem entry) {
        if (Boolean.TRUE.equals(entry.getNoLongerListed())) {
            throw new ValidationException(("Catalog item %s (%s) is no longer listed by its catalog: it was renumbered "
                    + "or removed. Use the item's current number").formatted(entry.getExternalItemKey(), entry.getItemName()));
        }
    }

    /** The service a catalog code names. A blank code is BrickLink; an unknown one is refused. */
    public static ExternalService.Service catalogOf(String catalogServiceCode) {
        if (isBlank(catalogServiceCode)) {
            return BRICKLINK;
        }
        String code = catalogServiceCode.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(ExternalService.Service.values())
                .filter(service -> service.getServiceCode().equals(code))
                .findFirst()
                .orElseThrow(() -> new ValidationException("catalogServiceCode is not a known service: " + catalogServiceCode));
    }

    /**
     * The catalog item with this key, of the given item type when one is given.
     *
     * @param itemTypeCode  the item type, or null or blank when the caller gave none
     * @param keyField      the request field that carries the key, for the message
     * @param itemTypeField the request field that carries the item type, for the message
     * @throws ValidationException when no item type is given and items of several types share the key
     */
    public static Optional<ExternalCatalogItem> findCatalogItem(
            ExternalCatalogItemDao externalCatalogItemDao,
            Integer externalServiceId,
            String itemTypeCode,
            String key,
            String keyField,
            String itemTypeField) {
        if (!isBlank(itemTypeCode)) {
            return externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(
                    externalServiceId, itemTypeCode.trim().toUpperCase(Locale.ROOT), key);
        }
        try {
            return externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(externalServiceId, key);
        } catch (AmbiguousCatalogItemException e) {
            throw new ValidationException("%s %s is used by more than one item type: %s. Add %s to say which one"
                    .formatted(keyField, key, e.describeCandidates(), itemTypeField));
        }
    }

    private static String ofItemType(String itemTypeCode) {
        return isBlank(itemTypeCode) ? "" : " of item type " + itemTypeCode.trim().toUpperCase(Locale.ROOT);
    }

    private ExternalCatalogItem resolveById(ItemInventoryRequest item) {
        if (!isBlank(item.getItemNumber()) || !isBlank(item.getCatalogServiceCode()) || !isBlank(item.getItemTypeCode())) {
            throw new ValidationException("Name the catalog entry by externalCatalogItemId, or by "
                    + "catalogServiceCode and itemNumber, not by both");
        }
        ExternalCatalogItem entry = externalCatalogItemDao.findByExternalCatalogItemId(item.getExternalCatalogItemId())
                .orElseThrow(() -> new ValidationException(
                        "Catalog item was not found for externalCatalogItemId " + item.getExternalCatalogItemId()));
        boolean identifies = ExternalService.Service.ofExternalServiceId(entry.getExternalServiceId())
                .filter(ExternalService.Service::identifiesOwnedItems)
                .isPresent();
        if (!identifies) {
            throw new ValidationException("Catalog item %d belongs to a catalog that does not identify owned items; use an entry of %s"
                    .formatted(item.getExternalCatalogItemId(), identityCatalogCodes()));
        }
        return entry;
    }

    private ExternalCatalogItem resolveByKey(ItemInventoryRequest item) {
        if (isBlank(item.getItemNumber())) {
            throw new ValidationException("itemNumber or externalCatalogItemId is required");
        }
        ExternalService.Service catalog = catalogOf(item.getCatalogServiceCode());
        if (!catalog.identifiesOwnedItems()) {
            throw new ValidationException("catalogServiceCode %s does not identify owned items; use %s"
                    .formatted(catalog.getServiceCode(), identityCatalogCodes()));
        }
        String key = item.getItemNumber().trim();
        Optional<ExternalCatalogItem> entry = findCatalogItem(
                externalCatalogItemDao, catalog.getExternalServiceId(), item.getItemTypeCode(), key,
                "itemNumber", "itemTypeCode");
        if (entry.isPresent()) {
            return entry.get();
        }
        if (catalog == BRICKLINK) {
            throw new ValidationException("BrickLink catalog item was not found for itemNumber " + key
                    + ofItemType(item.getItemTypeCode()));
        }
        throw new ValidationException(woodenEntryNotFound(key));
    }

    /**
     * A wooden entry is named by its key, and the likely mistake is to give its Product Number. When
     * the value is a Product Number, the message lists the keys of the entries that carry it.
     */
    private String woodenEntryNotFound(String key) {
        List<LegoWoodenToyCatalogEntry> sameNumber = legoWoodenToyCatalogDao.searchEntries(key, null, SUGGESTION_LIMIT);
        String message = "LEGO catalog entry was not found for itemNumber " + key
                + "; a wooden toy is named by its entry key, not its Product Number";
        if (sameNumber.isEmpty()) {
            return message;
        }
        return message + ". Entries with Product Number " + key + ": " + sameNumber.stream()
                .map(candidate -> "%s (%s, %s)".formatted(
                        candidate.getExternalItemKey(), candidate.getEnglishTitle(), candidate.getLaunchYearText()))
                .collect(Collectors.joining("; "));
    }

    private ExternalCatalogItem resolveSecondaryBricklink(ItemInventoryRequest item, ExternalCatalogItem primary) {
        if (isBlank(item.getSecondaryBricklinkItemNumber())) {
            if (!isBlank(item.getSecondaryBricklinkItemTypeCode())) {
                throw new ValidationException(
                        "secondaryBricklinkItemTypeCode is the item type of secondaryBricklinkItemNumber, which is missing");
            }
            return null;
        }
        if (BRICKLINK.getExternalServiceId().equals(primary.getExternalServiceId())) {
            throw new ValidationException("secondaryBricklinkItemNumber is for an item identified by another catalog; "
                    + "this item is already identified by BrickLink item " + primary.getExternalItemKey());
        }
        String key = item.getSecondaryBricklinkItemNumber().trim();
        return findCatalogItem(
                externalCatalogItemDao, BRICKLINK.getExternalServiceId(), item.getSecondaryBricklinkItemTypeCode(), key,
                "secondaryBricklinkItemNumber", "secondaryBricklinkItemTypeCode")
                .orElseThrow(() -> new ValidationException(
                        "BrickLink catalog item was not found for secondaryBricklinkItemNumber " + key
                                + ofItemType(item.getSecondaryBricklinkItemTypeCode())));
    }

    private static String identityCatalogCodes() {
        return Arrays.stream(ExternalService.Service.values())
                .filter(ExternalService.Service::identifiesOwnedItems)
                .map(ExternalService.Service::getServiceCode)
                .collect(Collectors.joining(" or "));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
