package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.PriceStatusDao;
import io.legohunter.data.dto.PriceStatus;

import java.util.Optional;

/**
 * Which price status a transaction line gets, and with it the item the line acquires.
 *
 * <p>The price of a line is its cost of type {@code PRICE}. The status says how good that price is:
 * <ul>
 *   <li>No status named: {@link PriceStatus.Code#TRANSACTION_PRICE} when the line has a price, the owner's own
 *       record of the transaction; {@link PriceStatus.Code#UNKNOWN} when it has none.</li>
 *   <li>{@link PriceStatus.Code#UNKNOWN} says that no price is stored, so it is refused on a line that has one.</li>
 *   <li>{@link PriceStatus.Code#UNSPLIT} goes with or without a price: the lot is not split yet.</li>
 *   <li>Every other status describes a stored price, so it is refused on a line that has none.</li>
 * </ul>
 */
public final class PriceStatusRule {
    private PriceStatusRule() {
    }

    /**
     * @param requested the status the request names, or null when it names none
     * @param hasPrice  whether the line has a cost of type {@code PRICE}
     * @return the status to store on the line
     * @throws ValidationException when the status is not known, or does not go with the price
     */
    public static String resolve(PriceStatusDao priceStatusDao, String requested, boolean hasPrice) {
        if (requested == null || requested.isBlank()) {
            return (hasPrice ? PriceStatus.Code.TRANSACTION_PRICE : PriceStatus.Code.UNKNOWN).code();
        }
        if (priceStatusDao.findByPriceStatusCode(requested).isEmpty()) {
            throw new ValidationException("Price status code was not found: " + requested);
        }
        // A status the table has and this code does not know by name describes a stored price, like most.
        Optional<PriceStatus.Code> known = PriceStatus.Code.ofCode(requested);
        if (hasPrice && known.isPresent() && !known.get().goesWithPrice()) {
            throw new ValidationException("priceStatusCode " + requested
                    + " says that no price is stored, and this transaction item has a cost with costTypeCode PRICE");
        }
        if (!hasPrice && !known.map(PriceStatus.Code::goesWithoutPrice).orElse(false)) {
            throw new ValidationException("priceStatusCode " + requested
                    + " describes a stored price, and this transaction item has no cost with costTypeCode PRICE");
        }
        return requested;
    }
}
