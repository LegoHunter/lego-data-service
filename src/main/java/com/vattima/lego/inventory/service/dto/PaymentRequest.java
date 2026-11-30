package com.vattima.lego.inventory.service.dto;

import com.vattima.lego.inventory.service.validation.ValueOfEnum;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import io.legohunter.data.enums.CurrencyCode;
import io.legohunter.data.validation.PaymentPlatformExists;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Valid
public class PaymentRequest {
    @NotNull
    private LocalDate paymentDate;

    @NotBlank
    @ValueOfEnum(enumClass = CurrencyCode.class)
    private String currencyCode;

    @NotBlank
    @ValueOfEnum(enumClass = CurrencyCode.class)
    private String sellerCurrencyCode;

    /**
     * Units of the other currency per 1 USD. Optional: 1 is assumed on a payment made and received in USD, and
     * a payment that converts may give {@link #sellerAmount} instead, from which the rate is computed.
     */
    @DecimalMin(value = "0.00001", message = "Must be greater than 0")
    private BigDecimal exchangeRate;

    /** What was paid, in {@link #currencyCode}. */
    @NotNull
    @DecimalMin(value = "0.00", message = "Must be greater than or equal to 0")
    private BigDecimal amount;

    /**
     * What the payment settled in {@link #sellerCurrencyCode}, as the statement or invoice shows it: 7720.00 for
     * a card charge of 987.32 USD that paid 7,720 DKK. Optional when both currencies are the same.
     */
    @DecimalMin(value = "0.00", message = "Must be greater than or equal to 0")
    private BigDecimal sellerAmount;

    @NotBlank
    @PaymentPlatformExists
    private String paymentPlatformName;

    @NotBlank
    private String paymentPlatformTransactionId;
}
