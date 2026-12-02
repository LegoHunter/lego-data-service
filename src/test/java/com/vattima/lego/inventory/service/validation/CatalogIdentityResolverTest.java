package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.dto.ItemInventoryRequest;
import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.AmbiguousCatalogItemException;
import io.legohunter.data.dao.ExternalCatalogItemDao;
import io.legohunter.data.dao.LegoWoodenToyCatalogDao;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.ExternalService;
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
class CatalogIdentityResolverTest {
    private static final int LEGO = 1;
    private static final int BRICKLINK = 2;
    private static final int REBRICKABLE = 9;

    @Mock private ExternalCatalogItemDao externalCatalogItemDao;
    @Mock private LegoWoodenToyCatalogDao legoWoodenToyCatalogDao;

    @InjectMocks
    private CatalogIdentityResolver resolver;

    @Test
    void aRequestWithoutACatalogMeansBricklink() {
        ExternalCatalogItem set = catalogItem(42, BRICKLINK, "7750-1");
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(BRICKLINK, "7750-1")).thenReturn(Optional.of(set));

        CatalogIdentityResolver.CatalogIdentity identity = resolver.resolve(ItemInventoryRequest.builder().itemNumber("7750-1").build());

        assertThat(identity.primary()).isSameAs(set);
        assertThat(identity.secondaryBricklink()).isNull();
    }

    @Test
    void aWoodenToyIsNamedByCatalogAndKeyWithItsBricklinkItemAsSecond() {
        ExternalCatalogItem ferry = catalogItem(7001, LEGO, "330-ferry-1957");
        ExternalCatalogItem bricklinkFerry = catalogItem(42, BRICKLINK, "330");
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(LEGO, "330-ferry-1957")).thenReturn(Optional.of(ferry));
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(BRICKLINK, "330")).thenReturn(Optional.of(bricklinkFerry));

        CatalogIdentityResolver.CatalogIdentity identity = resolver.resolve(ItemInventoryRequest.builder()
                .catalogServiceCode(" lego ")
                .itemNumber(" 330-ferry-1957 ")
                .secondaryBricklinkItemNumber(" 330 ")
                .build());

        assertThat(identity.primary()).isSameAs(ferry);
        assertThat(identity.secondaryBricklink()).isSameAs(bricklinkFerry);
    }

    @Test
    void anEntryCanBeNamedByItsIdAlone() {
        ExternalCatalogItem ferry = catalogItem(7001, LEGO, "330-ferry-1957");
        when(externalCatalogItemDao.findByExternalCatalogItemId(7001)).thenReturn(Optional.of(ferry));

        assertThat(resolver.resolve(ItemInventoryRequest.builder().externalCatalogItemId(7001).build()).primary()).isSameAs(ferry);

        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().externalCatalogItemId(7001).itemNumber("330").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("not by both");
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().externalCatalogItemId(7001).catalogServiceCode("LEGO").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("not by both");
    }

    @Test
    void anUnknownIdOrAnEntryOfACatalogThatDoesNotIdentifyItemsIsRefused() {
        when(externalCatalogItemDao.findByExternalCatalogItemId(1)).thenReturn(Optional.empty());
        when(externalCatalogItemDao.findByExternalCatalogItemId(2)).thenReturn(Optional.of(catalogItem(2, REBRICKABLE, "7750-1")));

        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().externalCatalogItemId(1).build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Catalog item was not found for externalCatalogItemId 1");
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().externalCatalogItemId(2).build()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("does not identify owned items");
    }

    @Test
    void theCatalogMustBeKnownAndMustIdentifyItems() {
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().catalogServiceCode("NOPE").itemNumber("1").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("catalogServiceCode is not a known service: NOPE");
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().catalogServiceCode("REBRICKABLE").itemNumber("1").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("catalogServiceCode REBRICKABLE does not identify owned items; use LEGO or BRICKLINK");
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().catalogServiceCode("LEGO").itemNumber(" ").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("itemNumber or externalCatalogItemId is required");

        verifyNoInteractions(externalCatalogItemDao);
    }

    @Test
    void anUnknownBricklinkNumberKeepsTheMessageItAlwaysHad() {
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(BRICKLINK, "1234-1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().itemNumber("1234-1").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("BrickLink catalog item was not found for itemNumber 1234-1");
        verifyNoInteractions(legoWoodenToyCatalogDao);
    }

    @Test
    void aProductNumberGivenAsAWoodenKeyIsRefusedWithTheKeysThatCarryIt() {
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(LEGO, "330")).thenReturn(Optional.empty());
        when(legoWoodenToyCatalogDao.searchEntries("330", null, 10)).thenReturn(List.of(
                LegoWoodenToyCatalogEntry.builder().externalItemKey("330-train-1943").englishTitle("Train").launchYearText("1943").build(),
                LegoWoodenToyCatalogEntry.builder().externalItemKey("330-ferry-1957").englishTitle("Ferry").launchYearText("1957").build()));

        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().catalogServiceCode("LEGO").itemNumber("330").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("LEGO catalog entry was not found for itemNumber 330; a wooden toy is named by its entry key, "
                        + "not its Product Number. Entries with Product Number 330: "
                        + "330-train-1943 (Train, 1943); 330-ferry-1957 (Ferry, 1957)");
    }

    @Test
    void anUnknownWoodenKeyThatIsNoProductNumberEitherIsRefusedPlainly() {
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(LEGO, "no-such-toy")).thenReturn(Optional.empty());
        when(legoWoodenToyCatalogDao.searchEntries("no-such-toy", null, 10)).thenReturn(List.of());

        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().catalogServiceCode("LEGO").itemNumber("no-such-toy").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("LEGO catalog entry was not found for itemNumber no-such-toy; a wooden toy is named by its entry key, "
                        + "not its Product Number");
    }

    @Test
    void aSecondBricklinkItemIsRefusedForAnItemBricklinkAlreadyIdentifiesAndWhenItIsUnknown() {
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(BRICKLINK, "7750-1"))
                .thenReturn(Optional.of(catalogItem(42, BRICKLINK, "7750-1")));
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(LEGO, "330-ferry-1957"))
                .thenReturn(Optional.of(catalogItem(7001, LEGO, "330-ferry-1957")));
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(BRICKLINK, "ferry")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder()
                .itemNumber("7750-1").secondaryBricklinkItemNumber("7740-1").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("already identified by BrickLink item 7750-1");
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder()
                .catalogServiceCode("LEGO").itemNumber("330-ferry-1957").secondaryBricklinkItemNumber("ferry").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("BrickLink catalog item was not found for secondaryBricklinkItemNumber ferry");
    }

    @Test
    void aNumberSharedByTwoItemTypesIsRefusedUntilTheRequestNamesTheType() {
        ExternalCatalogItem set = ExternalCatalogItem.builder().externalCatalogItemId(1).externalServiceId(BRICKLINK)
                .externalItemKey("918-1").itemTypeCode("S").itemName("Space Transport").build();
        ExternalCatalogItem gear = ExternalCatalogItem.builder().externalCatalogItemId(2).externalServiceId(BRICKLINK)
                .externalItemKey("918-1").itemTypeCode("G").itemName("Chevrolet - Tanker BP").build();
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(BRICKLINK, "918-1"))
                .thenThrow(new AmbiguousCatalogItemException("918-1", List.of(gear, set)));
        when(externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(BRICKLINK, "S", "918-1"))
                .thenReturn(Optional.of(set));
        when(externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(BRICKLINK, "B", "918-1"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().itemNumber("918-1").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("itemNumber 918-1 is used by more than one item type: G (Chevrolet - Tanker BP); "
                        + "S (Space Transport). Add itemTypeCode to say which one");
        assertThat(resolver.resolve(ItemInventoryRequest.builder().itemNumber("918-1").itemTypeCode(" s ").build()).primary())
                .isSameAs(set);
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().itemNumber("918-1").itemTypeCode("B").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("BrickLink catalog item was not found for itemNumber 918-1 of item type B");
    }

    @Test
    void theSecondBricklinkItemTakesItsOwnItemType() {
        ExternalCatalogItem gear = ExternalCatalogItem.builder().externalCatalogItemId(2).externalServiceId(BRICKLINK)
                .externalItemKey("240").itemTypeCode("G").itemName("Wooden Pull-Along - Squirrel with Cub").build();
        ExternalCatalogItem book = ExternalCatalogItem.builder().externalCatalogItemId(3).externalServiceId(BRICKLINK)
                .externalItemKey("240").itemTypeCode("B").itemName("Idea Book 240").build();
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(LEGO, "240-squirrel-1958"))
                .thenReturn(Optional.of(catalogItem(7002, LEGO, "240-squirrel-1958")));
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(BRICKLINK, "240"))
                .thenThrow(new AmbiguousCatalogItemException("240", List.of(book, gear)));
        when(externalCatalogItemDao.findByExternalServiceIdAndItemTypeCodeAndExternalItemKey(BRICKLINK, "G", "240"))
                .thenReturn(Optional.of(gear));

        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder()
                .catalogServiceCode("LEGO").itemNumber("240-squirrel-1958").secondaryBricklinkItemNumber("240").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("secondaryBricklinkItemNumber 240 is used by more than one item type: B (Idea Book 240); "
                        + "G (Wooden Pull-Along - Squirrel with Cub). Add secondaryBricklinkItemTypeCode to say which one");
        assertThat(resolver.resolve(ItemInventoryRequest.builder()
                .catalogServiceCode("LEGO").itemNumber("240-squirrel-1958")
                .secondaryBricklinkItemNumber("240").secondaryBricklinkItemTypeCode("G").build()).secondaryBricklink())
                .isSameAs(gear);
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder()
                .catalogServiceCode("LEGO").itemNumber("240-squirrel-1958").secondaryBricklinkItemTypeCode("G").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("secondaryBricklinkItemTypeCode is the item type of secondaryBricklinkItemNumber, which is missing");
    }

    @Test
    void anItemTypeBesideAnEntryIdIsRefused() {
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().externalCatalogItemId(42).itemTypeCode("S").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("not by both");
    }

    @Test
    void aBlankCatalogCodeIsBricklinkAndACodeIsReadWithoutCaseOrSpaces() {
        assertThat(CatalogIdentityResolver.catalogOf(null)).isEqualTo(ExternalService.Service.BRICKLINK);
        assertThat(CatalogIdentityResolver.catalogOf(" lego ")).isEqualTo(ExternalService.Service.LEGO);
    }

    @Test
    void anItemItsCatalogNoLongerListsIsRefusedForANewLink() {
        ExternalCatalogItem ferry = catalogItem(1771, BRICKLINK, "ferry");
        ferry.setItemName("Wooden Car Ferry");
        ferry.setNoLongerListed(true);
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(BRICKLINK, "ferry")).thenReturn(Optional.of(ferry));
        when(externalCatalogItemDao.findByExternalServiceIdAndExternalItemKey(LEGO, "330-ferry-1957"))
                .thenReturn(Optional.of(catalogItem(7001, LEGO, "330-ferry-1957")));
        String message = "Catalog item ferry (Wooden Car Ferry) is no longer listed by its catalog: it was renumbered "
                + "or removed. Use the item's current number";

        // As the second, BrickLink link of a wooden toy, and as the item's own identity.
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder()
                .catalogServiceCode("LEGO").itemNumber("330-ferry-1957").secondaryBricklinkItemNumber("ferry").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage(message);
        assertThatThrownBy(() -> resolver.resolve(ItemInventoryRequest.builder().itemNumber("ferry").build()))
                .isInstanceOf(ValidationException.class)
                .hasMessage(message);
    }

    private static ExternalCatalogItem catalogItem(int id, int serviceId, String key) {
        return ExternalCatalogItem.builder().externalCatalogItemId(id).externalServiceId(serviceId).externalItemKey(key).build();
    }
}
