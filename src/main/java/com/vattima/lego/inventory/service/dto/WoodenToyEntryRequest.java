package com.vattima.lego.inventory.service.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A custom wooden toys catalog entry: a toy LEGO's catalog does not list, described with the same fields as
 * one of LEGO's entries. The field sizes are those of the catalog tables.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WoodenToyEntryRequest {
    /**
     * The key that names the entry, in the style of LEGO's own: number, toy and year in lower-case words
     * joined by hyphens, such as {@code 330-ferry-1957}.
     */
    @NotBlank
    @Size(max = 100)
    @Pattern(regexp = "[a-z0-9]+(-[a-z0-9]+)*",
            message = "must be lower-case letters and digits in words joined by single hyphens, such as 330-ferry-1957")
    private String externalItemKey;

    @NotBlank
    @Size(max = 30)
    private String productNumber;

    @Size(max = 500)
    private String alternateNumberText;

    @Size(max = 250)
    private String originalTitle;

    @Size(max = 250)
    private String englishTitle;

    /** As text: it can hold two years or a decade. */
    @Size(max = 50)
    private String launchYearText;

    @Size(max = 50)
    private String exitYearText;

    @Size(max = 100)
    private String averageSizeText;

    @Size(max = 100)
    private String seriesText;

    @Size(max = 16000)
    private String notesOriginal;

    @Size(max = 16000)
    private String notesEnglish;

    @AssertTrue(message = "englishTitle or originalTitle is required")
    public boolean isTitleProvided() {
        return hasText(englishTitle) || hasText(originalTitle);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
