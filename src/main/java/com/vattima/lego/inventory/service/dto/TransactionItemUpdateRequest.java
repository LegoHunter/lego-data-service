package com.vattima.lego.inventory.service.dto;

import io.legohunter.data.validation.TransactionTypeExists;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TransactionItemUpdateRequest {
    @TransactionTypeExists
    private String transactionTypeCode;

    private String notes;

    /**
     * How good the price of the line is: a code of the lookup table {@code price_status}. Optional; omitted
     * leaves the status as it is. On an acquisition line the item gets the same status.
     */
    private String priceStatusCode;
}
