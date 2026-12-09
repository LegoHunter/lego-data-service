package com.vattima.lego.inventory.service.impl;

import com.vattima.lego.inventory.service.dto.WoodenToyBricklinkPairRequest;
import com.vattima.lego.inventory.service.exception.CatalogEntryRuleException;
import com.vattima.lego.inventory.service.exception.NotFoundException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.ExternalCatalogItemDao;
import io.legohunter.data.dao.LegoWoodenToyBricklinkPairDao;
import io.legohunter.data.dao.LegoWoodenToyCatalogDao;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.LegoWoodenToyBricklinkCandidate;
import io.legohunter.data.dto.LegoWoodenToyBricklinkPair;
import io.legohunter.data.dto.LegoWoodenToyCatalogItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WoodenToyBricklinkPairServiceImplTest {
    private static final int LEGO = 1;
    private static final int BRICKLINK = 2;
    private static final int TRAIN = 111389;
    private static final int PULLTRAIN7 = 46125;

    @Mock private ExternalCatalogItemDao externalCatalogItemDao;
    @Mock private LegoWoodenToyCatalogDao legoWoodenToyCatalogDao;
    @Mock private LegoWoodenToyBricklinkPairDao legoWoodenToyBricklinkPairDao;

    @InjectMocks private WoodenToyBricklinkPairServiceImpl service;

    @Test
    void aPairIsConfirmedByTheKeysOfBothSidesAndGearIsTheDefaultItemType() {
        woodenEntryExists();
        bricklinkItem("G", "pulltrain7", false);
        when(legoWoodenToyBricklinkPairDao.findPair(TRAIN, PULLTRAIN7)).thenReturn(Optional.empty());
        LegoWoodenToyBricklinkPair stored = LegoWoodenToyBricklinkPair.builder().legoWoodenToyBricklinkPairId(7).build();
        when(legoWoodenToyBricklinkPairDao.insertPair(TRAIN, PULLTRAIN7, "matched by eye")).thenReturn(stored);

        LegoWoodenToyBricklinkPair pair = service.confirmPair(WoodenToyBricklinkPairRequest.builder()
                .woodenToyKey(" 335-high-speed-train-1945 ")
                .bricklinkItemNumber(" pulltrain7 ")
                .note("  matched by eye ")
                .build());

        assertThat(pair).isSameAs(stored);
    }

    @Test
    void aBlankNoteIsStoredAsNoNoteAndTheItemTypeIsReadInUpperCase() {
        woodenEntryExists();
        bricklinkItem("B", "pulltrain7", false);
        when(legoWoodenToyBricklinkPairDao.findPair(TRAIN, PULLTRAIN7)).thenReturn(Optional.empty());

        service.confirmPair(WoodenToyBricklinkPairRequest.builder().woodenToyKey("335-high-speed-train-1945")
                .bricklinkItemNumber("pulltrain7").bricklinkItemTypeCode("b").note("  ").build());

        verify(legoWoodenToyBricklinkPairDao).insertPair(TRAIN, PULLTRAIN7, null);
    }

    @Test
    void anUnknownSideIsRefusedAndTheMessageNamesIt() {
        when(externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(LEGO, "W", "335"))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirmPair(WoodenToyBricklinkPairRequest.builder()
                .woodenToyKey("335").bricklinkItemNumber("pulltrain7").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("woodenToyKey 335")
                .hasMessageContaining("not its Product Number");

        woodenEntryExists();
        when(externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(BRICKLINK, "G", "pulltrain99"))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirmPair(WoodenToyBricklinkPairRequest.builder()
                .woodenToyKey("335-high-speed-train-1945").bricklinkItemNumber("pulltrain99").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("BrickLink catalog item was not found for bricklinkItemNumber pulltrain99 of item type G");

        verify(legoWoodenToyBricklinkPairDao, never()).insertPair(anyInt(), anyInt(), any());
    }

    @Test
    void anItemBricklinkNoLongerListsCannotBePairedAndAPairIsNotConfirmedTwice() {
        woodenEntryExists();
        bricklinkItem("G", "ferry", true);
        assertThatThrownBy(() -> service.confirmPair(WoodenToyBricklinkPairRequest.builder()
                .woodenToyKey("335-high-speed-train-1945").bricklinkItemNumber("ferry").build()))
                .isInstanceOf(CatalogEntryRuleException.class)
                .hasMessageContaining("BrickLink no longer lists item ferry");

        bricklinkItem("G", "pulltrain7", false);
        when(legoWoodenToyBricklinkPairDao.findPair(TRAIN, PULLTRAIN7)).thenReturn(Optional.of(
                LegoWoodenToyBricklinkPair.builder().legoWoodenToyBricklinkPairId(7).build()));
        assertThatThrownBy(() -> service.confirmPair(WoodenToyBricklinkPairRequest.builder()
                .woodenToyKey("335-high-speed-train-1945").bricklinkItemNumber("pulltrain7").build()))
                .isInstanceOf(CatalogEntryRuleException.class)
                .hasMessage("Wooden toys catalog entry 335-high-speed-train-1945 is already paired with BrickLink item pulltrain7, as pair 7");

        verify(legoWoodenToyBricklinkPairDao, never()).insertPair(anyInt(), anyInt(), any());
    }

    @Test
    void removingAPairThatDoesNotExistIsNotFound() {
        when(legoWoodenToyBricklinkPairDao.deletePair(7)).thenReturn(true);
        when(legoWoodenToyBricklinkPairDao.deletePair(8)).thenReturn(false);

        service.removePair(7);
        assertThatThrownBy(() -> service.removePair(8)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void candidatesAreOfferedForAKnownEntryOnly() {
        List<LegoWoodenToyBricklinkCandidate> candidates = List.of(LegoWoodenToyBricklinkCandidate.builder()
                .source(LegoWoodenToyBricklinkCandidate.SOURCE_CONFIRMED).bricklinkItemNumber("pulltrain7").build());
        when(legoWoodenToyCatalogDao.findItem(TRAIN)).thenReturn(Optional.of(new LegoWoodenToyCatalogItem()));
        when(legoWoodenToyCatalogDao.findItem(5)).thenReturn(Optional.empty());
        when(legoWoodenToyBricklinkPairDao.findCandidates(TRAIN)).thenReturn(candidates);

        assertThat(service.findCandidates(TRAIN)).isEqualTo(candidates);
        assertThatThrownBy(() -> service.findCandidates(5)).isInstanceOf(NotFoundException.class);
    }

    private void woodenEntryExists() {
        when(externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(
                LEGO, "W", "335-high-speed-train-1945"))
                .thenReturn(Optional.of(ExternalCatalogItem.builder().externalCatalogItemId(TRAIN).build()));
        when(legoWoodenToyCatalogDao.findItem(TRAIN)).thenReturn(Optional.of(new LegoWoodenToyCatalogItem()));
    }

    private void bricklinkItem(String itemType, String number, boolean noLongerListed) {
        when(externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(BRICKLINK, itemType, number))
                .thenReturn(Optional.of(ExternalCatalogItem.builder().externalCatalogItemId(PULLTRAIN7)
                        .noLongerListed(noLongerListed).build()));
    }
}
