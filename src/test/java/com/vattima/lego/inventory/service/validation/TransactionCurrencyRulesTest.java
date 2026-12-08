package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.exception.ValidationException;
import com.vattima.lego.inventory.service.validation.TransactionCurrencyRules.CostLine;
import com.vattima.lego.inventory.service.validation.TransactionCurrencyRules.PaymentLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionCurrencyRulesTest {

    @Test
    void acceptsOneCurrencyAtRateOne() {
        assertThatCode(() -> TransactionCurrencyRules.validate(
                List.of(cost("USD", "100.00"), cost("USD", "12.49")),
                List.of(payment("USD", "USD", "1.00000", "112.49"))))
                .doesNotThrowAnyException();
    }

    @Test
    void acceptsOneCurrencyThatIsNotUsd() {
        assertThatCode(() -> TransactionCurrencyRules.validate(
                List.of(cost("CAD", "50.00")),
                List.of(payment("CAD", "CAD", "1", "50.00"))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsARateOtherThanOneWithOneCurrency() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("USD", "100.00")),
                List.of(payment("USD", "USD", "1.3606", "100.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("exchangeRate must be 1 when the transaction uses one currency [USD]: 1.3606");
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("CAD", "100.00")),
                List.of(payment("CAD", "CAD", "1.3606", "100.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("exchangeRate must be 1 when the transaction uses one currency [CAD]: 1.3606");
    }

    @Test
    void aUsdPaymentNeedsNoRate() {
        assertThatCode(() -> TransactionCurrencyRules.validate(
                List.of(cost("USD", "123.45")),
                List.of(payment("USD", "USD", null, "123.45"))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsAMissingRateOnAPaymentMadeInAnotherCurrency() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("CAD", "50.00")),
                List.of(payment("CAD", "CAD", null, "50.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("exchangeRate is required on a payment made in CAD: 1 when the whole transaction is in CAD, "
                        + "otherwise the units of CAD per 1 USD");
    }

    @Test
    void rejectsAConvertedPaymentWithNeitherRateNorAmountSettled() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("DKK", "7720.00")),
                List.of(payment("USD", "DKK", null, "987.32"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("A payment from USD to DKK needs sellerAmount (what it settled in DKK) or exchangeRate "
                        + "(units of DKK per 1 USD)");
    }

    @Test
    void rejectsARateOfZero() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("USD", "100.00")),
                List.of(payment("USD", "CAD", "0", "100.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("exchangeRate must be greater than 0: 0");
    }

    @Test
    void keepsTheExactTotalsCheckForOneCurrency() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("USD", "2.00")),
                List.of(payment("USD", "USD", "1", "1.99"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Total payments must equal total costs. costs=2.00, payments=1.99");
    }

    /** Set 138-1: 900 USD + 4.99 USD PayPal fee + shipping in CAD, paid 987.27 USD at 1 USD = 1.3606 CAD. */
    @Test
    void acceptsThePurchaseFromCanadaWhicheverWayTheShippingCentRounds() {
        for (String shippingCad : List.of("111.95", "111.96")) {
            assertThatCode(() -> TransactionCurrencyRules.validate(
                    List.of(cost("USD", "900.00"), cost("USD", "4.99"), cost("CAD", shippingCad)),
                    List.of(payment("USD", "CAD", "1.3606", "987.27"))))
                    .as("shipping %s CAD", shippingCad)
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void acceptsAPaymentMadeInTheOtherCurrency() {
        // 100 USD price + 20 CAD shipping = 156.06 CAD at 1.3606 per USD.
        assertThatCode(() -> TransactionCurrencyRules.validate(
                List.of(cost("USD", "100.00"), cost("CAD", "20.00")),
                List.of(payment("CAD", "CAD", "1.3606", "156.06"))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsTwoCurrenciesThatAreMoreThanACentPerConvertedLineApart() {
        // The 40 CAD shipping first quoted for 138-1 leaves the 987.27 USD payment about 52.88 USD over.
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("USD", "900.00"), cost("USD", "4.99"), cost("CAD", "40.00")),
                List.of(payment("USD", "CAD", "1.3606", "987.27"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Total payments must equal total costs in USD at 1.3606 per USD. costs=934.3888, "
                        + "payments=987.2700");
    }

    @Test
    void rejectsAThirdCurrency() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("USD", "100.00"), cost("EUR", "10.00")),
                List.of(payment("USD", "CAD", "1.3606", "110.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("A transaction may use at most two currencies, USD and the other party's: [USD, EUR, CAD]");
    }

    @Test
    void rejectsTwoCurrenciesWithoutUsd() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("EUR", "100.00")),
                List.of(payment("EUR", "CAD", "1.5", "100.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("A transaction with two currencies must have USD as one of them: [EUR, CAD]");
    }

    /**
     * The Svendborg auction: hammer price, buyer's fee and shipping in DKK, charged to a card as 987.32 USD, and
     * the bank's foreign transaction fee charged separately in USD.
     */
    @Test
    void acceptsACardChargeGivenAsTwoAmountsPlusAUsdOnlyFeePayment() {
        List<CostLine> costs = List.of(cost("DKK", "5600"), cost("DKK", "1120"), cost("DKK", "1000"), cost("USD", "29.61"));

        assertThatCode(() -> TransactionCurrencyRules.validate(costs,
                List.of(settled("USD", "987.32", "DKK", "7720.00"), payment("USD", "USD", null, "29.61"))))
                .doesNotThrowAnyException();
        // The same purchase as it reads back from the database: rates at five decimals, both amounts stored.
        assertThatCode(() -> TransactionCurrencyRules.validate(costs,
                List.of(new PaymentLine("USD", "DKK", new BigDecimal("7.81915"), new BigDecimal("987.32000"), new BigDecimal("7720.00000")),
                        new PaymentLine("USD", "USD", new BigDecimal("1.00000"), new BigDecimal("29.61000"), new BigDecimal("29.61000")))))
                .doesNotThrowAnyException();
    }

    @Test
    void acceptsPaymentsMadeOnDifferentDaysAtDifferentRates() {
        // 6,720 DKK for the item charged one day at 7.819, 1,000 DKK shipping charged later at 7.830.
        List<CostLine> costs = List.of(cost("DKK", "5600"), cost("DKK", "1120"), cost("DKK", "1000"));

        assertThatCode(() -> TransactionCurrencyRules.validate(costs,
                List.of(settled("USD", "859.44", "DKK", "6720.00"), settled("USD", "127.71", "DKK", "1000.00"))))
                .doesNotThrowAnyException();
        assertThatCode(() -> TransactionCurrencyRules.validate(costs,
                List.of(payment("USD", "DKK", "7.819", "859.44"), payment("USD", "DKK", "7.830", "127.71"))))
                .as("the same two payments given by their rates")
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsPaymentsThatDoNotSettleTheCostsInTheOtherCurrency() {
        // The second charge is entered as settling 100 DKK instead of 1,000.
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("DKK", "6720"), cost("DKK", "1000")),
                List.of(settled("USD", "859.44", "DKK", "6720.00"), settled("USD", "127.71", "DKK", "100.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Total payments must equal total costs in USD at 6.90878 per USD. costs=1117.4191, "
                        + "payments=987.1500");
    }

    @Test
    void rejectsAWrongRateOnOneOfTwoPayments() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("DKK", "6720"), cost("DKK", "1000")),
                List.of(payment("USD", "DKK", "7.819", "859.44"), payment("USD", "DKK", "8.830", "127.71"))))
                .isInstanceOf(ValidationException.class)
                .hasMessageStartingWith("Total payments must equal total costs in USD at ");
    }

    @Test
    void rejectsARateOtherThanOneOnAUsdOnlyPaymentOfATransactionWithTwoCurrencies() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("DKK", "7720"), cost("USD", "29.61")),
                List.of(settled("USD", "987.32", "DKK", "7720.00"), payment("USD", "USD", "7.81915", "29.61"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("exchangeRate must be 1 on a payment made and received in USD: 7.81915");
    }

    @Test
    void rejectsCostsInAnotherCurrencyThatNoPaymentSettles() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(
                List.of(cost("DKK", "7720")),
                List.of(payment("USD", "USD", null, "987.32"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("The transaction uses DKK, so at least one payment must say what it settled in DKK: "
                        + "a payment to or in DKK with sellerAmount or exchangeRate");
    }

    @Test
    void completesAPaymentWithWhatItLeavesOut() {
        assertThat(TransactionCurrencyRules.complete(payment("USD", "USD", null, "123.45")))
                .isEqualTo(new PaymentLine("USD", "USD", new BigDecimal("1.00000"), new BigDecimal("123.45"), new BigDecimal("123.45")));
        assertThat(TransactionCurrencyRules.complete(settled("USD", "987.32", "DKK", "7720.00")))
                .as("the rate is computed from the two amounts")
                .isEqualTo(new PaymentLine("USD", "DKK", new BigDecimal("7.81915"), new BigDecimal("987.32"), new BigDecimal("7720.00")));
        assertThat(TransactionCurrencyRules.complete(payment("USD", "CAD", "1.3606", "987.27")))
                .as("the amount settled is computed from the rate, to the cent")
                .isEqualTo(new PaymentLine("USD", "CAD", new BigDecimal("1.36060"), new BigDecimal("987.27"), new BigDecimal("1343.28")));
        assertThat(TransactionCurrencyRules.complete(settled("DKK", "7720.00", "USD", "987.32")))
                .as("paid in the other currency to a party paid in USD: the rate is still DKK per USD")
                .isEqualTo(new PaymentLine("DKK", "USD", new BigDecimal("7.81915"), new BigDecimal("7720.00"), new BigDecimal("987.32")));
    }

    @Test
    void aRateAndAnAmountSettledMustAgree() {
        assertThatCode(() -> TransactionCurrencyRules.complete(
                new PaymentLine("USD", "DKK", new BigDecimal("7.82"), new BigDecimal("987.32"), new BigDecimal("7720.00"))))
                .as("7.82 is the computed 7.81915 to the two decimals it was given with")
                .doesNotThrowAnyException();
        assertThatCode(() -> TransactionCurrencyRules.complete(
                new PaymentLine("USD", "CAD", new BigDecimal("1.36060"), new BigDecimal("10.00"), new BigDecimal("13.61"))))
                .as("a small payment stored from its rate: the amount settled was rounded to the cent")
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> TransactionCurrencyRules.complete(
                new PaymentLine("USD", "DKK", new BigDecimal("7.5"), new BigDecimal("987.32"), new BigDecimal("7720.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("exchangeRate 7.5 does not agree with amount 987.32 USD and sellerAmount 7720.00 DKK, which give "
                        + "7.81915. Send sellerAmount alone, or correct one of them");
    }

    @Test
    void anAmountSettledMustEqualTheAmountWhenNothingIsConverted() {
        assertThatThrownBy(() -> TransactionCurrencyRules.complete(
                new PaymentLine("USD", "USD", null, new BigDecimal("29.61"), new BigDecimal("30.00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("sellerAmount must equal amount on a payment made and received in USD: amount 29.61, "
                        + "sellerAmount 30.00");
    }

    @Test
    void rejectsNoPayments() {
        assertThatThrownBy(() -> TransactionCurrencyRules.validate(List.of(cost("USD", "1.00")), List.of()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("At least one payment is required");
    }

    private static CostLine cost(String currency, String amount) {
        return new CostLine(currency, new BigDecimal(amount));
    }

    private static PaymentLine payment(String currency, String sellerCurrency, String rate, String amount) {
        return new PaymentLine(currency, sellerCurrency, rate == null ? null : new BigDecimal(rate), new BigDecimal(amount), null);
    }

    /** A payment given by its two amounts: what was paid and what that settled. */
    private static PaymentLine settled(String currency, String amount, String sellerCurrency, String sellerAmount) {
        return new PaymentLine(currency, sellerCurrency, null, new BigDecimal(amount), new BigDecimal(sellerAmount));
    }
}
