package com.vattima.lego.inventory.service.api;

import com.vattima.lego.inventory.service.dto.WoodenToyEntryRequest;
import com.vattima.lego.inventory.service.dto.WoodenToyEntryResponse;
import io.legohunter.data.dto.LegoWoodenToyCatalogItemImage;

import java.util.List;

/**
 * Custom entries of the wooden toys catalog, and custom pictures on any entry.
 *
 * <p>LEGO's own entries and pictures change only through a capture: nothing here edits or removes them.
 */
public interface LegoWoodenToyCatalogService {
    /** One entry in full, with its pictures without their bytes. */
    WoodenToyEntryResponse findEntry(Integer externalCatalogItemId);

    /** Adds a custom entry. Its key must not be taken by another entry of the catalog. */
    WoodenToyEntryResponse createCustomEntry(WoodenToyEntryRequest request);

    /** Replaces the fields of a custom entry, its key included. One of LEGO's entries is refused. */
    WoodenToyEntryResponse updateCustomEntry(Integer externalCatalogItemId, WoodenToyEntryRequest request);

    /** An entry's pictures in order, without their bytes. */
    List<LegoWoodenToyCatalogItemImage> findImages(Integer externalCatalogItemId);

    /** One picture of the entry with its bytes. */
    LegoWoodenToyCatalogItemImage findImageWithBytes(Integer externalCatalogItemId, Long imageId);

    /**
     * Adds a custom picture to an entry, LEGO's or custom, after the pictures it already has.
     *
     * @param sourceNote who made or posted the picture, and where
     * @param sourceUrl  where the picture came from; may be null
     */
    LegoWoodenToyCatalogItemImage addCustomImage(Integer externalCatalogItemId, byte[] bytes, String fileName,
                                                 String sourceUrl, String sourceNote);

    /** Removes a custom picture. One of LEGO's pictures is refused. */
    void removeCustomImage(Integer externalCatalogItemId, Long imageId);
}
