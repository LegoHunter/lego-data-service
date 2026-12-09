package com.vattima.lego.inventory.service.impl;

import com.vattima.lego.inventory.service.api.WoodenToyBricklinkPairService;
import com.vattima.lego.inventory.service.dto.WoodenToyBricklinkPairRequest;
import com.vattima.lego.inventory.service.exception.CatalogEntryRuleException;
import com.vattima.lego.inventory.service.exception.NotFoundException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.ExternalCatalogItemDao;
import io.legohunter.data.dao.LegoWoodenToyBricklinkPairDao;
import io.legohunter.data.dao.LegoWoodenToyCatalogDao;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.ExternalService;
import io.legohunter.data.dto.LegoWoodenToyBricklinkCandidate;
import io.legohunter.data.dto.LegoWoodenToyBricklinkPair;
import io.legohunter.data.dto.LegoWoodenToyCatalogItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Owner-confirmed pairs of a wooden toys catalog entry and a BrickLink catalog item.
 *
 * <ul>
 *   <li>A pair names both sides by their own keys, so the same request works in every environment.</li>
 *   <li>A pair is many to many: one entry can have several BrickLink items, and one BrickLink item several
 *       entries.</li>
 *   <li>An item BrickLink no longer lists cannot be confirmed: it could not be listed. A pair whose item is
 *       dropped later stays, and reads as no longer listed.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class WoodenToyBricklinkPairServiceImpl implements WoodenToyBricklinkPairService {
    private static final int LEGO = ExternalService.Service.LEGO.getExternalServiceId();
    private static final int BRICKLINK = ExternalService.Service.BRICKLINK.getExternalServiceId();

    private final ExternalCatalogItemDao externalCatalogItemDao;
    private final LegoWoodenToyCatalogDao legoWoodenToyCatalogDao;
    private final LegoWoodenToyBricklinkPairDao legoWoodenToyBricklinkPairDao;

    @Override
    @Transactional(readOnly = true)
    public List<LegoWoodenToyBricklinkPair> findPairs() {
        return legoWoodenToyBricklinkPairDao.findAllPairs();
    }

    @Override
    @Transactional
    public LegoWoodenToyBricklinkPair confirmPair(WoodenToyBricklinkPairRequest request) {
        String woodenToyKey = request.getWoodenToyKey().trim();
        String bricklinkNumber = request.getBricklinkItemNumber().trim();
        String bricklinkType = request.getBricklinkItemTypeCode() == null || request.getBricklinkItemTypeCode().isBlank()
                ? LegoWoodenToyBricklinkPairDao.BRICKLINK_GEAR_ITEM_TYPE
                : request.getBricklinkItemTypeCode().trim().toUpperCase(Locale.ROOT);

        ExternalCatalogItem woodenToy = externalCatalogItemDao
                .findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(LEGO, LegoWoodenToyCatalogItem.ITEM_TYPE_CODE, woodenToyKey)
                .filter(entry -> legoWoodenToyCatalogDao.findItem(entry.getExternalCatalogItemId()).isPresent())
                .orElseThrow(() -> new ValidationException(("Wooden toys catalog entry was not found for woodenToyKey %s; "
                        + "an entry is named by its key, not its Product Number").formatted(woodenToyKey)));
        ExternalCatalogItem bricklinkItem = externalCatalogItemDao
                .findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(BRICKLINK, bricklinkType, bricklinkNumber)
                .orElseThrow(() -> new ValidationException("BrickLink catalog item was not found for bricklinkItemNumber %s of item type %s"
                        .formatted(bricklinkNumber, bricklinkType)));
        if (Boolean.TRUE.equals(bricklinkItem.getNoLongerListed())) {
            throw new CatalogEntryRuleException(("BrickLink no longer lists item %s of item type %s: it was renumbered or "
                    + "removed, so it cannot be paired").formatted(bricklinkNumber, bricklinkType));
        }
        Optional<LegoWoodenToyBricklinkPair> existing = legoWoodenToyBricklinkPairDao.findPair(
                woodenToy.getExternalCatalogItemId(), bricklinkItem.getExternalCatalogItemId());
        if (existing.isPresent()) {
            throw new CatalogEntryRuleException("Wooden toys catalog entry %s is already paired with BrickLink item %s, as pair %d"
                    .formatted(woodenToyKey, bricklinkNumber, existing.get().getLegoWoodenToyBricklinkPairId()));
        }
        String note = request.getNote() == null || request.getNote().isBlank() ? null : request.getNote().trim();
        return legoWoodenToyBricklinkPairDao.insertPair(
                woodenToy.getExternalCatalogItemId(), bricklinkItem.getExternalCatalogItemId(), note);
    }

    @Override
    @Transactional
    public void removePair(Integer pairId) {
        if (!legoWoodenToyBricklinkPairDao.deletePair(pairId)) {
            throw new NotFoundException("Wooden toy and BrickLink pair [%s] was not found".formatted(pairId));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<LegoWoodenToyBricklinkCandidate> findCandidates(Integer woodenToyCatalogItemId) {
        if (legoWoodenToyCatalogDao.findItem(woodenToyCatalogItemId).isEmpty()) {
            throw new NotFoundException("Wooden toys catalog entry [%s] was not found".formatted(woodenToyCatalogItemId));
        }
        return legoWoodenToyBricklinkPairDao.findCandidates(woodenToyCatalogItemId);
    }
}
