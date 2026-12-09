package com.vattima.lego.inventory.service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Confirms that a BrickLink catalog item is a wooden toys catalog entry. Both sides are named by their own
 * keys, which are the same in every environment.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WoodenToyBricklinkPairRequest {
    /** The wooden entry's key, such as {@code 335-high-speed-train-1945}. Not its Product Number. */
    @NotBlank
    private String woodenToyKey;
    /** BrickLink's item number, such as {@code pulltrain7}. */
    @NotBlank
    private String bricklinkItemNumber;
    /** BrickLink's item type of that number. Gear ({@code G}) when omitted. */
    private String bricklinkItemTypeCode;
    /** Which version of the toy the BrickLink item is, or why the two are paired. */
    @Size(max = 500)
    private String note;
}
