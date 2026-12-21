package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.PriceStatusDao;
import io.legohunter.data.dto.PriceStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PriceStatusRuleTest {
    private static final Set<String> KNOWN = Set.of(PriceStatus.TRANSACTION_PRICE, PriceStatus.ALLOCATED,
            PriceStatus.ESTIMATED, PriceStatus.CATALOG_PRICE, PriceStatus.UNKNOWN, PriceStatus.UNSPLIT);

    private final PriceStatusDao priceStatusDao = mock(PriceStatusDao.class);

    @BeforeEach
    void theLookupTableHoldsTheSixStatuses() {
        when(priceStatusDao.findByPriceStatusCode(anyString())).thenAnswer(invocation -> {
            String code = invocation.getArgument(0);
            return KNOWN.contains(code)
                    ? Optional.of(PriceStatus.builder().priceStatusCode(code).build())
                    : Optional.empty();
        });
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void noStatusNamedFollowsThePrice(String requested) {
        PriceStatusDao untouched = mock(PriceStatusDao.class);

        assertThat(PriceStatusRule.resolve(untouched, requested, true)).isEqualTo(PriceStatus.TRANSACTION_PRICE);
        assertThat(PriceStatusRule.resolve(untouched, requested, false)).isEqualTo(PriceStatus.UNKNOWN);
        verifyNoInteractions(untouched);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRANSACTION_PRICE", "ALLOCATED", "ESTIMATED", "CATALOG_PRICE", "UNSPLIT"})
    void aStatusThatDescribesAPriceIsKeptOnALineThatHasOne(String requested) {
        assertThat(PriceStatusRule.resolve(priceStatusDao, requested, true)).isEqualTo(requested);
    }

    @Test
    void unknownIsRefusedOnALineThatHasAPrice() {
        assertThatThrownBy(() -> PriceStatusRule.resolve(priceStatusDao, PriceStatus.UNKNOWN, true))
                .isInstanceOf(ValidationException.class)
                .hasMessageStartingWith("priceStatusCode UNKNOWN says that no price is stored");
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNKNOWN", "UNSPLIT"})
    void unknownAndUnsplitGoWithALineThatHasNoPrice(String requested) {
        assertThat(PriceStatusRule.resolve(priceStatusDao, requested, false)).isEqualTo(requested);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRANSACTION_PRICE", "ALLOCATED", "ESTIMATED", "CATALOG_PRICE"})
    void aStatusThatDescribesAPriceIsRefusedOnALineThatHasNone(String requested) {
        assertThatThrownBy(() -> PriceStatusRule.resolve(priceStatusDao, requested, false))
                .isInstanceOf(ValidationException.class)
                .hasMessage("priceStatusCode " + requested
                        + " describes a stored price, and this transaction item has no cost with costTypeCode PRICE");
    }

    @Test
    void aStatusThatIsNotInTheLookupTableIsRefused() {
        assertThatThrownBy(() -> PriceStatusRule.resolve(priceStatusDao, "KNOWN", true))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Price status code was not found: KNOWN");
    }
}
