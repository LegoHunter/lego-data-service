package com.vattima.lego.inventory.service.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.vattima.lego.inventory.service.validation.ValidUpperCaseCharacter;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import io.legohunter.data.validation.ConditionCodeExists;
import io.legohunter.data.validation.TransactionTypeExists;
import com.vattima.lego.inventory.service.validation.UniqueCostTypeCode;
import org.hibernate.validator.constraints.Range;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Valid
public class ItemInventoryRequest {
    /**
     * The key of the catalog entry that identifies the item, in the catalog {@link #catalogServiceCode}
     * names: a BrickLink item number, or the key of a wooden toys catalog entry. Required unless
     * {@link #externalCatalogItemId} is given. Checked against the catalog by the service.
     */
    private String itemNumber;

    /**
     * The item type of {@link #itemNumber}: for BrickLink {@code S} (set), {@code G} (gear) or {@code B}
     * (book). Optional. Needed only when items of several types share the number, as set {@code 918-1} and
     * gear item {@code 918-1} do; such a number without a type is refused.
     */
    private String itemTypeCode;

    /** The catalog {@link #itemNumber} belongs to: {@code BRICKLINK} or {@code LEGO}. Omitted means BrickLink. */
    private String catalogServiceCode;

    /** The catalog entry by its id, instead of {@link #catalogServiceCode} and {@link #itemNumber}. */
    private Integer externalCatalogItemId;

    /**
     * The BrickLink item of the same toy, for an item identified by another catalog. It becomes a
     * secondary catalog link.
     */
    private String secondaryBricklinkItemNumber;

    /** The item type of {@link #secondaryBricklinkItemNumber}, as {@link #itemTypeCode} is for {@link #itemNumber}. */
    private String secondaryBricklinkItemTypeCode;

    private String description;

    @NotNull
    @Min(value = 1)
    private Integer boxNumber;

    @NotNull
    @ValidUpperCaseCharacter(allowedChars = {"N", "U"}, message = "Must be N or U")
    private String newOrUsed;

    @NotNull
    @ValidUpperCaseCharacter(allowedChars = {"C", "I"}, message = "Must be C or I")
    private String completeness;

    @NotNull
    private Boolean sealed;

    @NotNull
    private Boolean builtOnce;

    @NotBlank
    @ConditionCodeExists
    private String itemConditionCode;

    @NotBlank
    @ConditionCodeExists
    private String boxConditionCode;

    @NotBlank
    @ConditionCodeExists
    private String instructionsConditionCode;

    @NotBlank
    @TransactionTypeExists
    @JsonAlias("transactionType")
    private String transactionTypeCode;

    @NotEmpty
    @UniqueCostTypeCode
    private List<@Valid CostRequest> costs;

    /**
     * How good the price of this item is: a code of the lookup table {@code price_status}, such as
     * {@code ESTIMATED} or {@code ALLOCATED}. Optional. Omitted means {@code TRANSACTION_PRICE}, the owner's own
     * record of the transaction. Stored on the transaction item and on the item alike.
     */
    private String priceStatusCode;

    @NotNull
    private Boolean forSale;

    @NotNull
    @Range(min = 1, max = 1, message = "Must be 1")
    private Integer quantity;

    @NotNull
    private Boolean active;
    /** Set only by lower-environment seeding; refused in PROD. */
    @Valid
    private SeedSourceRequest seedSource;

    @AssertTrue(message = "New acquisition intake must use forSale=false; sale intent is set to KEEP by the service")
    public boolean isForSaleCompatibleWithNewAcquisition() {
        return !Boolean.TRUE.equals(forSale);
    }
}
