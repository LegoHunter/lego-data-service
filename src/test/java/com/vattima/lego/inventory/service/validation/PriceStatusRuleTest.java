package com.vattima.lego.inventory.service.validation;

import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.PriceStatusDao;
import io.legohunter.data.dto.PriceStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PriceStatusRuleTest {
    /** A row of the lookup table that this build of the code does not know by name. */
    private static final String ADDED_LATER = "APPRAISED";
    private static final Set<String> KNOWN = Stream.concat(
                    Arrays.stream(PriceStatus.Code.values()).map(PriceStatus.Code::code), Stream.of(ADDED_LATER))
            .collect(Collectors.toSet());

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

        assertThat(PriceStatusRule.resolve(untouched, requested, true))
                .isEqualTo(PriceStatus.Code.TRANSACTION_PRICE.code());
        assertThat(PriceStatusRule.resolve(untouched, requested, false)).isEqualTo(PriceStatus.Code.UNKNOWN.code());
        verifyNoInteractions(untouched);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRANSACTION_PRICE", "ALLOCATED", "ESTIMATED", "CATALOG_PRICE", "UNSPLIT"})
    void aStatusThatDescribesAPriceIsKeptOnALineThatHasOne(String requested) {
        assertThat(PriceStatusRule.resolve(priceStatusDao, requested, true)).isEqualTo(requested);
    }

    @Test
    void unknownIsRefusedOnALineThatHasAPrice() {
        assertThatThrownBy(() -> PriceStatusRule.resolve(priceStatusDao, PriceStatus.Code.UNKNOWN.code(), true))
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
    void aStatusTheTableHasAndTheCodeDoesNotKnowByNameCountsAsOneThatDescribesAPrice() {
        assertThat(PriceStatus.Code.ofCode(ADDED_LATER)).isEmpty();

        assertThat(PriceStatusRule.resolve(priceStatusDao, ADDED_LATER, true)).isEqualTo(ADDED_LATER);
        assertThatThrownBy(() -> PriceStatusRule.resolve(priceStatusDao, ADDED_LATER, false))
                .isInstanceOf(ValidationException.class)
                .hasMessageStartingWith("priceStatusCode APPRAISED describes a stored price");
    }

    @Test
    void aStatusThatIsNotInTheLookupTableIsRefused() {
        assertThatThrownBy(() -> PriceStatusRule.resolve(priceStatusDao, "KNOWN", true))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Price status code was not found: KNOWN");
    }
}
