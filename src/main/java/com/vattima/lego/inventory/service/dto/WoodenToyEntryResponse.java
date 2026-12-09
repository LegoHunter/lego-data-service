package com.vattima.lego.inventory.service.dto;

import io.legohunter.data.dto.LegoWoodenToyBricklinkCandidate;
import io.legohunter.data.dto.LegoWoodenToyCatalogItemImage;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.ZonedDateTime;
import java.util.List;

/** One wooden toys catalog entry in full: its catalog item, its detail fields and its pictures without their bytes. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WoodenToyEntryResponse {
    private Integer externalCatalogItemId;
    private String externalItemKey;
    /** {@code LEGO_COM} for one of LEGO's entries, {@code CUSTOM} for one added by hand. */
    private String entrySource;
    private String itemName;
    private String itemUrl;
    private Integer yearReleased;
    private String productNumber;
    private String alternateNumberText;
    private String originalTitle;
    private String englishTitle;
    private String launchYearText;
    private String exitYearText;
    private String averageSizeText;
    private String seriesText;
    private String notesOriginal;
    private String notesEnglish;
    private ZonedDateTime createdAt;
    private ZonedDateTime updatedAt;
    private List<LegoWoodenToyCatalogItemImage> images;
    /**
     * The BrickLink items offered for the entry: pairs the owner has confirmed first, then what the number
     * rule suggests. An offer only: nothing is linked from it. Null when candidates were not looked up.
     */
    private List<LegoWoodenToyBricklinkCandidate> bricklinkCandidates;
}
