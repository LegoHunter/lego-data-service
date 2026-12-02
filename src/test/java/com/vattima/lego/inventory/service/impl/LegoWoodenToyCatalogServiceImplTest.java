package com.vattima.lego.inventory.service.impl;

import com.vattima.lego.inventory.service.dto.WoodenToyEntryRequest;
import com.vattima.lego.inventory.service.dto.WoodenToyEntryResponse;
import com.vattima.lego.inventory.service.exception.CatalogEntryRuleException;
import com.vattima.lego.inventory.service.exception.NotFoundException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.ExternalCatalogItemDao;
import io.legohunter.data.dao.LegoWoodenToyCatalogDao;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.LegoWoodenToyCatalogItem;
import io.legohunter.data.dto.LegoWoodenToyCatalogItemImage;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LegoWoodenToyCatalogServiceImplTest {
    private static final int LEGO = 1;
    private static final int ENTRY = 9001;

    @Mock private ExternalCatalogItemDao externalCatalogItemDao;
    @Mock private LegoWoodenToyCatalogDao legoWoodenToyCatalogDao;

    private LegoWoodenToyCatalogServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new LegoWoodenToyCatalogServiceImpl(externalCatalogItemDao, legoWoodenToyCatalogDao, 1_000_000);
    }

    @Test
    void aCustomEntryIsStoredAsAWoodenToyOfTheLegoServiceMarkedCustom() {
        when(externalCatalogItemDao.findAllByExternalServiceIdAndExternalItemKey(LEGO, "27-locomotive-1936"))
                .thenReturn(List.of());
        when(externalCatalogItemDao.insert(any())).thenAnswer(invocation -> {
            ExternalCatalogItem item = invocation.getArgument(0);
            item.setExternalCatalogItemId(ENTRY);
            return item;
        });
        when(legoWoodenToyCatalogDao.upsertItem(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WoodenToyEntryResponse response = service.createCustomEntry(WoodenToyEntryRequest.builder()
                .externalItemKey("27-locomotive-1936")
                .productNumber(" 27 ")
                .originalTitle("Lokomotiv")
                .englishTitle("  ")
                .launchYearText("ca. 1936 or 1937")
                .notesEnglish("Bought at auction")
                .build());

        ArgumentCaptor<ExternalCatalogItem> catalogItem = ArgumentCaptor.forClass(ExternalCatalogItem.class);
        verify(externalCatalogItemDao).insert(catalogItem.capture());
        assertThat(catalogItem.getValue().getExternalServiceId()).isEqualTo(LEGO);
        assertThat(catalogItem.getValue().getItemTypeCode()).isEqualTo("W");
        assertThat(catalogItem.getValue().getExternalItemKey()).isEqualTo("27-locomotive-1936");
        assertThat(catalogItem.getValue().getExternalUniqueKey()).isNull();
        assertThat(catalogItem.getValue().getItemUrl()).isNull();
        assertThat(catalogItem.getValue().getItemName()).isEqualTo("Lokomotiv");
        assertThat(catalogItem.getValue().getYearReleased()).isEqualTo(1936);

        ArgumentCaptor<LegoWoodenToyCatalogItem> detail = ArgumentCaptor.forClass(LegoWoodenToyCatalogItem.class);
        verify(legoWoodenToyCatalogDao).upsertItem(detail.capture());
        assertThat(detail.getValue().getExternalCatalogItemId()).isEqualTo(ENTRY);
        assertThat(detail.getValue().getEntrySource()).isEqualTo("CUSTOM");
        assertThat(detail.getValue().getProductNumber()).isEqualTo("27");
        assertThat(detail.getValue().getProductNumberSortable()).isEqualTo("0027");
        assertThat(detail.getValue().getEnglishTitle()).isNull();
        assertThat(detail.getValue().getCapturedAt()).isNull();

        assertThat(response.getExternalCatalogItemId()).isEqualTo(ENTRY);
        assertThat(response.getEntrySource()).isEqualTo("CUSTOM");
        assertThat(response.getImages()).isEmpty();
    }

    @Test
    void aKeyAnotherEntryUsesIsRefusedAndNothingIsStored() {
        when(externalCatalogItemDao.findAllByExternalServiceIdAndExternalItemKey(LEGO, "330-ferry-1957"))
                .thenReturn(List.of(ExternalCatalogItem.builder().externalCatalogItemId(7001).itemName("Ferry").build()));

        assertThatThrownBy(() -> service.createCustomEntry(request("330-ferry-1957")))
                .isInstanceOf(CatalogEntryRuleException.class)
                .hasMessage("externalItemKey 330-ferry-1957 is already used by catalog entry 7001 (Ferry)");
        verify(externalCatalogItemDao, never()).insert(any());
    }

    @Test
    void aCustomEntryCanBeEditedAndKeepItsOwnKey() {
        when(legoWoodenToyCatalogDao.findItem(ENTRY)).thenReturn(Optional.of(detail("CUSTOM")));
        when(externalCatalogItemDao.findAllByExternalServiceIdAndExternalItemKey(LEGO, "27-locomotive-1936"))
                .thenReturn(List.of(ExternalCatalogItem.builder().externalCatalogItemId(ENTRY).build()));
        when(legoWoodenToyCatalogDao.upsertItem(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(legoWoodenToyCatalogDao.findImages(ENTRY)).thenReturn(List.of());

        WoodenToyEntryResponse response = service.updateCustomEntry(ENTRY, request("27-locomotive-1936"));

        ArgumentCaptor<ExternalCatalogItem> catalogItem = ArgumentCaptor.forClass(ExternalCatalogItem.class);
        verify(externalCatalogItemDao).update(catalogItem.capture());
        assertThat(catalogItem.getValue().getExternalCatalogItemId()).isEqualTo(ENTRY);
        assertThat(catalogItem.getValue().getItemTypeCode()).isEqualTo("W");
        assertThat(response.getEntrySource()).isEqualTo("CUSTOM");
    }

    @Test
    void oneOfLegosEntriesCannotBeEdited() {
        when(legoWoodenToyCatalogDao.findItem(ENTRY)).thenReturn(Optional.of(detail("LEGO_COM")));

        assertThatThrownBy(() -> service.updateCustomEntry(ENTRY, request("330-ferry-1957")))
                .isInstanceOf(CatalogEntryRuleException.class)
                .hasMessageContaining("is one of LEGO's entries");
        verify(externalCatalogItemDao, never()).update(any());
        verify(legoWoodenToyCatalogDao, never()).upsertItem(any());
    }

    @Test
    void anUnknownEntryIsNotFound() {
        when(legoWoodenToyCatalogDao.findItem(ENTRY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findEntry(ENTRY)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.updateCustomEntry(ENTRY, request("x"))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.addCustomImage(ENTRY, png(), "a.png", null, "mine"))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void aCustomPictureIsStoredOnOneOfLegosEntriesAfterThePicturesItHas() throws IOException {
        byte[] bytes = png();
        when(legoWoodenToyCatalogDao.findItem(ENTRY)).thenReturn(Optional.of(detail("LEGO_COM")));
        when(legoWoodenToyCatalogDao.findImage(eq(ENTRY), anyString())).thenReturn(Optional.empty());
        when(legoWoodenToyCatalogDao.findImages(ENTRY)).thenReturn(List.of(
                LegoWoodenToyCatalogItemImage.builder().sortOrder(0).build(),
                LegoWoodenToyCatalogItemImage.builder().sortOrder(2).build()));
        when(legoWoodenToyCatalogDao.insertImage(any())).thenAnswer(invocation -> invocation.getArgument(0));

        LegoWoodenToyCatalogItemImage answer = service.addCustomImage(ENTRY, bytes, " ferry-box.png ",
                " https://example.org/post/1 ", " Posted by a collector in a community group ");

        ArgumentCaptor<LegoWoodenToyCatalogItemImage> stored = ArgumentCaptor.forClass(LegoWoodenToyCatalogItemImage.class);
        verify(legoWoodenToyCatalogDao).insertImage(stored.capture());
        LegoWoodenToyCatalogItemImage image = stored.getValue();
        assertThat(image.getImageSource()).isEqualTo("CUSTOM");
        assertThat(image.getSortOrder()).isEqualTo(3);
        assertThat(image.getContentType()).isEqualTo("image/png");
        assertThat(image.getWidth()).isEqualTo(3);
        assertThat(image.getHeight()).isEqualTo(2);
        assertThat(image.getByteSize()).isEqualTo(bytes.length);
        assertThat(image.getSha256()).matches("[0-9a-f]{64}");
        assertThat(image.getSourceAssetId()).isNull();
        assertThat(image.getFileName()).isEqualTo("ferry-box.png");
        assertThat(image.getSourceUrl()).isEqualTo("https://example.org/post/1");
        assertThat(image.getSourceNote()).isEqualTo("Posted by a collector in a community group");
        assertThat(answer.getImage()).as("the answer does not send the bytes back").isNull();
    }

    @Test
    void theSamePictureIsNotStoredTwiceForOneEntry() throws IOException {
        when(legoWoodenToyCatalogDao.findItem(ENTRY)).thenReturn(Optional.of(detail("CUSTOM")));
        when(legoWoodenToyCatalogDao.findImage(eq(ENTRY), anyString())).thenReturn(Optional.of(
                LegoWoodenToyCatalogItemImage.builder().legoWoodenToyCatalogItemImageId(55L).imageSource("LEGO_COM").build()));

        assertThatThrownBy(() -> service.addCustomImage(ENTRY, png(), "a.png", null, "mine"))
                .isInstanceOf(CatalogEntryRuleException.class)
                .hasMessage("Wooden toys catalog entry 9001 already holds this picture as picture 55 (LEGO_COM)");
        verify(legoWoodenToyCatalogDao, never()).insertImage(any());
    }

    @Test
    void aPictureNeedsBytesASourceNoteAnAcceptedFormatAndASizeWithinTheLimit() throws IOException {
        when(legoWoodenToyCatalogDao.findItem(ENTRY)).thenReturn(Optional.of(detail("CUSTOM")));
        byte[] png = png();

        assertThatThrownBy(() -> service.addCustomImage(ENTRY, new byte[0], "a.png", null, "mine"))
                .isInstanceOf(ValidationException.class).hasMessage("The picture file is empty");
        assertThatThrownBy(() -> service.addCustomImage(ENTRY, new byte[1_000_001], "a.png", null, "mine"))
                .isInstanceOf(ValidationException.class).hasMessageContaining("more than the limit of 1000000");
        assertThatThrownBy(() -> service.addCustomImage(ENTRY, png, "a.png", null, "  "))
                .isInstanceOf(ValidationException.class).hasMessageStartingWith("sourceNote is required");
        assertThatThrownBy(() -> service.addCustomImage(ENTRY, "not a picture".getBytes(StandardCharsets.UTF_8),
                "a.txt", null, "mine"))
                .isInstanceOf(ValidationException.class).hasMessageStartingWith("The file is not a picture");
        verify(legoWoodenToyCatalogDao, never()).insertImage(any());
    }

    @Test
    void aWebpPictureIsAcceptedWithoutItsSizeInPixels() {
        byte[] webp = "RIFF\0\0\0\0WEBPVP8 rest".getBytes(StandardCharsets.US_ASCII);
        when(legoWoodenToyCatalogDao.findItem(ENTRY)).thenReturn(Optional.of(detail("CUSTOM")));
        when(legoWoodenToyCatalogDao.findImage(eq(ENTRY), anyString())).thenReturn(Optional.empty());
        when(legoWoodenToyCatalogDao.findImages(ENTRY)).thenReturn(List.of());
        when(legoWoodenToyCatalogDao.insertImage(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.addCustomImage(ENTRY, webp, "a.webp", null, "mine");

        ArgumentCaptor<LegoWoodenToyCatalogItemImage> stored = ArgumentCaptor.forClass(LegoWoodenToyCatalogItemImage.class);
        verify(legoWoodenToyCatalogDao).insertImage(stored.capture());
        assertThat(stored.getValue().getContentType()).isEqualTo("image/webp");
        assertThat(stored.getValue().getWidth()).isNull();
        assertThat(stored.getValue().getSortOrder()).isZero();
    }

    @Test
    void onlyACustomPictureCanBeRemoved() {
        when(legoWoodenToyCatalogDao.findImages(ENTRY)).thenReturn(List.of(
                LegoWoodenToyCatalogItemImage.builder().legoWoodenToyCatalogItemImageId(1L).imageSource("LEGO_COM").build(),
                LegoWoodenToyCatalogItemImage.builder().legoWoodenToyCatalogItemImageId(2L).imageSource("CUSTOM").build()));
        when(legoWoodenToyCatalogDao.deleteImage(2L, "CUSTOM")).thenReturn(true);

        service.removeCustomImage(ENTRY, 2L);
        verify(legoWoodenToyCatalogDao).deleteImage(2L, "CUSTOM");

        assertThatThrownBy(() -> service.removeCustomImage(ENTRY, 1L))
                .isInstanceOf(CatalogEntryRuleException.class)
                .hasMessageContaining("is one of LEGO's pictures");
        verify(legoWoodenToyCatalogDao, never()).deleteImage(eq(1L), anyString());
        assertThatThrownBy(() -> service.removeCustomImage(ENTRY, 3L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aPictureIsReadOnlyThroughTheEntryItBelongsTo() {
        when(legoWoodenToyCatalogDao.findImageWithBytes(anyLong())).thenReturn(Optional.of(
                LegoWoodenToyCatalogItemImage.builder().externalCatalogItemId(ENTRY).image(new byte[]{1}).build()));

        assertThat(service.findImageWithBytes(ENTRY, 7L).getImage()).containsExactly(1);
        assertThatThrownBy(() -> service.findImageWithBytes(ENTRY + 1, 7L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theSortableNumberPadsTheLeadingNumberAsLegosEntriesDo() {
        assertThat(LegoWoodenToyCatalogServiceImpl.sortable("1")).isEqualTo("0001");
        assertThat(LegoWoodenToyCatalogServiceImpl.sortable("330")).isEqualTo("0330");
        assertThat(LegoWoodenToyCatalogServiceImpl.sortable("104/a")).isEqualTo("0104/a");
        assertThat(LegoWoodenToyCatalogServiceImpl.sortable("1735")).isEqualTo("1735");
        assertThat(LegoWoodenToyCatalogServiceImpl.sortable("A1")).isEqualTo("A1");
    }

    @Test
    void theRequestNeedsAKeyInLegosStyleANumberAndATitle() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

        assertThat(validator.validate(request("27-locomotive-1936"))).isEmpty();
        assertThat(validator.validate(request("27 Locomotive"))).hasSize(1);
        assertThat(validator.validate(request("27--locomotive"))).hasSize(1);
        WoodenToyEntryRequest untitled = request("27-locomotive-1936");
        untitled.setEnglishTitle(null);
        assertThat(validator.validate(untitled)).extracting(violation -> violation.getMessage())
                .containsExactly("englishTitle or originalTitle is required");
        WoodenToyEntryRequest unnumbered = request("27-locomotive-1936");
        unnumbered.setProductNumber(" ");
        assertThat(validator.validate(unnumbered)).hasSize(1);
    }

    private static WoodenToyEntryRequest request(String key) {
        return WoodenToyEntryRequest.builder().externalItemKey(key).productNumber("27").englishTitle("Locomotive").build();
    }

    private static LegoWoodenToyCatalogItem detail(String entrySource) {
        return LegoWoodenToyCatalogItem.builder().externalCatalogItemId(ENTRY).entrySource(entrySource)
                .productNumber("27").build();
    }

    private static byte[] png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }
}
