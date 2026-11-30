package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.enums.CurrencyCode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.Currency;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The currency rules every transaction must meet, both when it is created and after each correction
 * (HOMELAB-130, HOMELAB-185).
 *
 * <ul>
 *   <li>A transaction uses one currency, or two: USD and the other party's currency. Every cost's and payment's
 *       {@code currencyCode} and every payment's {@code sellerCurrencyCode} count.</li>
 *   <li>A payment says what was paid ({@code amount}, in {@code currencyCode}) and what that settled
 *       ({@code sellerAmount}, in {@code sellerCurrencyCode}). Its {@code exchangeRate} is the number of units of
 *       the other currency per 1 USD (PayPal's form: "1 USD = 1.3606 CAD"). A payment that converts gives the
 *       amount settled or the rate; the other one is computed. See {@link #complete}.</li>
 *   <li>Each payment has its own rate: payments made on different days are converted at different rates.
 *       A payment made and received in USD has rate 1.</li>
 *   <li>Payments equal costs. With two currencies both sides are compared in USD. Costs in the other currency
 *       are converted at the transaction's effective rate: everything the payments settled in the other
 *       currency, divided by what that cost in USD. The totals may differ by at most one cent per converted
 *       line, because each converted line can be a rounding cent away.</li>
 * </ul>
 */
public final class TransactionCurrencyRules {
    public static final String HOME_CURRENCY = CurrencyCode.USD.name();
    /** Decimals of a stored exchange rate. */
    public static final int RATE_SCALE = 5;

    private static final MathContext CONVERSION = new MathContext(20, RoundingMode.HALF_EVEN);
    private static final BigDecimal CENT = new BigDecimal("0.01");

    /** One cost: its currency and amount. */
    public record CostLine(String currencyCode, BigDecimal amount) {
    }

    /**
     * One payment: the currency paid, the other party's currency, the rate, the amount paid and the amount that
     * settled in the other party's currency. The rate or the amount settled may be null: see {@link #complete}.
     */
    public record PaymentLine(String currencyCode, String sellerCurrencyCode, BigDecimal exchangeRate, BigDecimal amount,
                              BigDecimal sellerAmount) {
    }

    /** What one payment is worth on each side. A side the payment does not touch is zero. */
    private record Sides(BigDecimal usd, BigDecimal other, boolean converts) {
    }

    private TransactionCurrencyRules() {
    }

    /**
     * Fills in what a payment leaves out, and refuses a payment that contradicts itself. The result has both
     * {@code exchangeRate} (at {@link #RATE_SCALE} decimals) and {@code sellerAmount}, ready to store.
     *
     * <ul>
     *   <li>Made and received in USD: rate 1 and the amount settled equals the amount paid. Either may be left
     *       out; any other value is refused.</li>
     *   <li>Made and received in another currency: the amount settled equals the amount paid. The rate is
     *       required, because only it gives the payment's value in USD (1 when the whole transaction is in
     *       that currency).</li>
     *   <li>Converted from one currency to the other: the amount settled or the rate is required. With the
     *       amount, the rate is computed; with the rate, the amount is. When both are given the rate must
     *       reproduce the amount settled, within what rounding can do.</li>
     * </ul>
     */
    public static PaymentLine complete(PaymentLine payment) {
        BigDecimal amount = payment.amount();
        BigDecimal rate = payment.exchangeRate();
        BigDecimal sellerAmount = payment.sellerAmount();
        if (amount == null) {
            throw new ValidationException("amount is required on every payment");
        }
        if (rate != null && rate.signum() <= 0) {
            throw new ValidationException("exchangeRate must be greater than 0: " + rate);
        }
        if (sellerAmount != null && sellerAmount.signum() < 0) {
            throw new ValidationException("sellerAmount must not be negative: " + sellerAmount);
        }

        String paid = payment.currencyCode();
        String received = payment.sellerCurrencyCode();
        if (Objects.equals(paid, received)) {
            if (sellerAmount != null && sellerAmount.compareTo(amount) != 0) {
                throw new ValidationException("sellerAmount must equal amount on a payment made and received in "
                        + paid + ": amount " + amount.toPlainString() + ", sellerAmount " + sellerAmount.toPlainString());
            }
            if (HOME_CURRENCY.equals(paid)) {
                if (rate != null && rate.compareTo(BigDecimal.ONE) != 0) {
                    throw new ValidationException("exchangeRate must be 1 on a payment made and received in USD: " + rate);
                }
                rate = BigDecimal.ONE;
            } else if (rate == null) {
                throw new ValidationException("exchangeRate is required on a payment made in " + paid
                        + ": 1 when the whole transaction is in " + paid + ", otherwise the units of " + paid + " per 1 USD");
            }
            return new PaymentLine(paid, received, storedRate(rate), amount, amount);
        }

        // A converted payment. The rate is always units of the other currency per 1 USD, whichever way it went.
        boolean fromUsd = HOME_CURRENCY.equals(paid);
        if (sellerAmount == null && rate == null) {
            throw new ValidationException("A payment from " + paid + " to " + received + " needs sellerAmount (what it "
                    + "settled in " + received + ") or exchangeRate (units of " + (fromUsd ? received : paid) + " per 1 USD)");
        }
        if (sellerAmount == null) {
            BigDecimal settled = fromUsd ? amount.multiply(rate, CONVERSION) : amount.divide(rate, CONVERSION);
            return new PaymentLine(paid, received, storedRate(rate), amount,
                    settled.setScale(minorUnits(received), RoundingMode.HALF_EVEN));
        }
        if (amount.signum() <= 0 || sellerAmount.signum() <= 0) {
            throw new ValidationException("A payment from " + paid + " to " + received + " needs an amount and a "
                    + "sellerAmount greater than 0 to give a rate: amount " + amount.toPlainString()
                    + ", sellerAmount " + sellerAmount.toPlainString());
        }
        BigDecimal computed = fromUsd ? sellerAmount.divide(amount, CONVERSION) : amount.divide(sellerAmount, CONVERSION);
        if (rate != null) {
            // The two agree when the rate reproduces the amount settled, allowing for what rounding can do:
            // one smallest unit of the settled currency, plus one step of the rate's last decimal.
            BigDecimal expected = fromUsd ? amount.multiply(rate, CONVERSION) : amount.divide(rate, CONVERSION);
            BigDecimal oneStepOfTheRate = BigDecimal.ONE.movePointLeft(Math.max(rate.scale(), 0));
            BigDecimal allowed = BigDecimal.ONE.movePointLeft(minorUnits(received))
                    .add(expected.multiply(oneStepOfTheRate, CONVERSION).divide(rate, CONVERSION));
            if (expected.subtract(sellerAmount).abs().compareTo(allowed) > 0) {
                throw new ValidationException("exchangeRate " + rate.toPlainString() + " does not agree with amount "
                        + amount.toPlainString() + " " + paid + " and sellerAmount " + sellerAmount.toPlainString() + " "
                        + received + ", which give " + displayRate(computed) + ". Send sellerAmount alone, or correct one of them");
            }
        }
        return new PaymentLine(paid, received, storedRate(computed), amount, sellerAmount);
    }

    /** Applies every rule above; throws {@link ValidationException} on the first one broken. */
    public static void validate(Collection<CostLine> costs, Collection<PaymentLine> payments) {
        List<CostLine> costLines = costs.stream().filter(Objects::nonNull).toList();
        List<PaymentLine> paymentLines = payments.stream().filter(Objects::nonNull).toList();
        if (paymentLines.isEmpty()) {
            throw new ValidationException("At least one payment is required");
        }

        Set<String> currencies = currencies(costLines, paymentLines);
        if (currencies.size() > 2) {
            throw new ValidationException("A transaction may use at most two currencies, USD and the other party's: "
                    + currencies);
        }
        if (currencies.size() == 2 && !currencies.contains(HOME_CURRENCY)) {
            throw new ValidationException("A transaction with two currencies must have USD as one of them: " + currencies);
        }

        if (currencies.size() <= 1) {
            paymentLines.forEach(payment -> {
                if (payment.exchangeRate() != null && payment.exchangeRate().compareTo(BigDecimal.ONE) != 0) {
                    throw new ValidationException("exchangeRate must be 1 when the transaction uses one currency "
                            + currencies + ": " + payment.exchangeRate());
                }
                complete(payment);
            });
            validateTotals(sum(costLines.stream().map(CostLine::amount)), sum(paymentLines.stream().map(PaymentLine::amount)),
                    BigDecimal.ZERO, "");
            return;
        }

        String otherCurrency = currencies.stream().filter(currency -> !HOME_CURRENCY.equals(currency)).findFirst().orElseThrow();
        List<Sides> sides = paymentLines.stream().map(TransactionCurrencyRules::sides).toList();
        BigDecimal convertedUsd = sum(sides.stream().filter(Sides::converts).map(Sides::usd));
        BigDecimal settledInOther = sum(sides.stream().filter(Sides::converts).map(Sides::other));
        if (convertedUsd.signum() <= 0 || settledInOther.signum() <= 0) {
            throw new ValidationException("The transaction uses " + otherCurrency + ", so at least one payment must say "
                    + "what it settled in " + otherCurrency + ": a payment to or in " + otherCurrency
                    + " with sellerAmount or exchangeRate");
        }
        BigDecimal effectiveRate = settledInOther.divide(convertedUsd, CONVERSION);

        long convertedLines = Stream.concat(
                        costLines.stream().map(CostLine::currencyCode),
                        paymentLines.stream().map(PaymentLine::currencyCode))
                .filter(currency -> !HOME_CURRENCY.equals(currency))
                .count();
        BigDecimal costTotal = sum(costLines.stream().map(cost -> toUsd(cost.currencyCode(), cost.amount(), effectiveRate)));
        BigDecimal paymentTotal = sum(sides.stream().map(Sides::usd));
        validateTotals(costTotal, paymentTotal, CENT.multiply(BigDecimal.valueOf(convertedLines)),
                " in USD at " + displayRate(effectiveRate) + " per USD");
    }

    /**
     * The USD and other-currency value of one payment in a transaction with two currencies. A payment that
     * leaves out the amount settled (one recorded before it was stored) is valued by its rate, unrounded.
     */
    private static Sides sides(PaymentLine payment) {
        PaymentLine complete = complete(payment);
        String paid = complete.currencyCode();
        String received = complete.sellerCurrencyCode();
        BigDecimal amount = complete.amount();
        BigDecimal rate = payment.exchangeRate() != null ? payment.exchangeRate() : complete.exchangeRate();
        boolean paidInUsd = HOME_CURRENCY.equals(paid);
        if (Objects.equals(paid, received)) {
            return paidInUsd
                    ? new Sides(amount, BigDecimal.ZERO, false)
                    : new Sides(amount.divide(rate, CONVERSION), amount, true);
        }
        if (paidInUsd) {
            BigDecimal settled = payment.sellerAmount() != null ? payment.sellerAmount() : amount.multiply(rate, CONVERSION);
            return new Sides(amount, settled, true);
        }
        BigDecimal usd = payment.sellerAmount() != null ? payment.sellerAmount() : amount.divide(rate, CONVERSION);
        return new Sides(usd, amount, true);
    }

    private static Set<String> currencies(List<CostLine> costs, List<PaymentLine> payments) {
        Set<String> currencies = new LinkedHashSet<>();
        costs.stream().map(CostLine::currencyCode).filter(Objects::nonNull).forEach(currencies::add);
        payments.forEach(payment -> {
            if (payment.currencyCode() != null) {
                currencies.add(payment.currencyCode());
            }
            if (payment.sellerCurrencyCode() != null) {
                currencies.add(payment.sellerCurrencyCode());
            }
        });
        return currencies;
    }

    private static BigDecimal toUsd(String currencyCode, BigDecimal amount, BigDecimal rate) {
        if (amount == null) {
            return BigDecimal.ZERO;
        }
        return HOME_CURRENCY.equals(currencyCode) ? amount : amount.divide(rate, CONVERSION);
    }

    private static BigDecimal sum(Stream<BigDecimal> amounts) {
        return amounts.filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static void validateTotals(BigDecimal costTotal, BigDecimal paymentTotal, BigDecimal tolerance, String basis) {
        if (costTotal.subtract(paymentTotal).abs().compareTo(tolerance) > 0) {
            throw new ValidationException("Total payments must equal total costs" + basis + ". costs="
                    + display(costTotal, tolerance) + ", payments=" + display(paymentTotal, tolerance));
        }
    }

    private static String display(BigDecimal amount, BigDecimal tolerance) {
        return tolerance.signum() == 0 ? amount.toPlainString() : amount.setScale(4, RoundingMode.HALF_EVEN).toPlainString();
    }

    private static BigDecimal storedRate(BigDecimal rate) {
        return rate.setScale(RATE_SCALE, RoundingMode.HALF_EVEN);
    }

    private static String displayRate(BigDecimal rate) {
        return storedRate(rate).stripTrailingZeros().toPlainString();
    }

    /** Decimals of a currency's smallest unit: 2 for most, 0 for the yen. 2 when the code is not a known currency. */
    private static int minorUnits(String currencyCode) {
        try {
            int digits = Currency.getInstance(currencyCode).getDefaultFractionDigits();
            return digits < 0 ? 2 : digits;
        } catch (IllegalArgumentException | NullPointerException unknownCurrency) {
            return 2;
        }
    }
}
