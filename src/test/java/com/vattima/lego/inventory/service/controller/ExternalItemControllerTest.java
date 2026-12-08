package com.vattima.lego.inventory.service.controller;

import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.AmbiguousCatalogItemException;
import io.legohunter.data.dao.ExternalCatalogItemDao;
import io.legohunter.data.dao.LegoWoodenToyCatalogDao;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.LegoWoodenToyCatalogEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExternalItemControllerTest {
    @Mock private ExternalCatalogItemDao externalCatalogItemDao;
    @Mock private LegoWoodenToyCatalogDao legoWoodenToyCatalogDao;

    @InjectMocks
    private ExternalItemController controller;

    @Test
    void lookupWithoutACatalogSearchesBricklinkAsBefore() {
        ExternalCatalogItem set = ExternalCatalogItem.builder().externalCatalogItemId(42).externalItemKey("7750-1").build();
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(2, "7750-1")).thenReturn(Optional.of(set));
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(2, "330-ferry-1957")).thenReturn(Optional.empty());

        assertThat(controller.findByItemNumber("7750-1", null, null).getBody()).contains(set);
        assertThat(controller.findByItemNumber("330-ferry-1957", " ", null).getBody()).isEmpty();
    }

    @Test
    void lookupSearchesTheCatalogTheCallerNames() {
        ExternalCatalogItem ferry = ExternalCatalogItem.builder().externalCatalogItemId(7001).externalItemKey("330-ferry-1957").build();
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(1, "330-ferry-1957")).thenReturn(Optional.of(ferry));

        assertThat(controller.findByItemNumber("330-ferry-1957", "lego", null).getBody()).contains(ferry);
    }

    @Test
    void lookupOfANumberSharedByTwoItemTypesNeedsTheType() {
        ExternalCatalogItem set = ExternalCatalogItem.builder().externalCatalogItemId(1).externalItemKey("918-1")
                .itemTypeCode("S").itemName("Space Transport").build();
        ExternalCatalogItem gear = ExternalCatalogItem.builder().externalCatalogItemId(2).externalItemKey("918-1")
                .itemTypeCode("G").itemName("Chevrolet - Tanker BP").build();
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(2, "918-1"))
                .thenThrow(new AmbiguousCatalogItemException("918-1", List.of(gear, set)));
        when(externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(2, "G", "918-1"))
                .thenReturn(Optional.of(gear));

        assertThatThrownBy(() -> controller.findByItemNumber("918-1", null, null))
                .isInstanceOf(ValidationException.class)
                .hasMessage("itemNumber 918-1 is used by more than one item type: G (Chevrolet - Tanker BP); "
                        + "S (Space Transport). Add itemTypeCode to say which one");
        assertThat(controller.findByItemNumber("918-1", null, "g").getBody()).contains(gear);
    }

    @Test
    void lookupRefusesAnUnknownCatalog() {
        assertThatThrownBy(() -> controller.findByItemNumber("7750-1", "NOPE", null))
                .isInstanceOf(ValidationException.class)
                .hasMessage("catalogServiceCode is not a known service: NOPE");
        verifyNoInteractions(externalCatalogItemDao);
    }

    @Test
    void woodenToysSearchPassesNumberAndTitleThroughWithADefaultLimit() {
        List<LegoWoodenToyCatalogEntry> entries = List.of(
                LegoWoodenToyCatalogEntry.builder().externalItemKey("330-train-1943").build(),
                LegoWoodenToyCatalogEntry.builder().externalItemKey("330-ferry-1957").build());
        when(legoWoodenToyCatalogDao.searchEntries("330", null, 50)).thenReturn(entries);
        when(legoWoodenToyCatalogDao.searchEntries(null, "ferry", 5)).thenReturn(entries.subList(1, 2));

        assertThat(controller.searchWoodenToys("330", null, null).getBody()).isEqualTo(entries);
        assertThat(controller.searchWoodenToys(null, "ferry", 5).getBody()).hasSize(1);
    }

    @Test
    void woodenToysSearchNeedsSomethingToSearchForAndASaneLimit() {
        assertThatThrownBy(() -> controller.searchWoodenToys(" ", null, null))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Wooden toys search needs productNumber, title, or both");
        assertThatThrownBy(() -> controller.searchWoodenToys("330", null, 0))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Wooden toys search limit must be between 1 and 200");
        assertThatThrownBy(() -> controller.searchWoodenToys("330", null, 201))
                .isInstanceOf(ValidationException.class);
        verifyNoInteractions(legoWoodenToyCatalogDao);
    }
}
