package com.vattima.lego.inventory.service.advice;

import com.vattima.lego.inventory.service.dto.ApiErrorResponse;
import com.vattima.lego.inventory.service.dto.MarketplaceListingBlockedResponse;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessIssue;
import com.vattima.lego.inventory.service.exception.MarketplaceListingBlockedException;
import com.vattima.lego.inventory.service.exception.NotFoundException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import com.vattima.lego.inventory.service.dto.ApiValidationError;
import com.vattima.lego.inventory.service.exception.DuplicatePartyException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.lang.reflect.Method;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ItemInventoryControllerAdviceTest {
    private final ItemInventoryControllerAdvice advice = new ItemInventoryControllerAdvice();

    @Test
    void duplicatePartyReturnsConflictWithOneErrorPerMatch() {
        ApiValidationError match = ApiValidationError.builder()
                .field("partyEmail").message("Party [12] already has this email").code("DUPLICATE_PARTY").build();

        ResponseEntity<ApiErrorResponse> response =
                advice.duplicatePartyHandler(new DuplicatePartyException(List.of(match)));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("A matching party already exists");
        assertThat(response.getBody().getErrors()).containsExactly(match);
    }

    @Test
    void aRefusedMarketplaceListingActionReturnsBadRequestWithOneEntryPerBlocker() {
        MarketplaceListingReadinessIssue inactive = MarketplaceListingReadinessIssue.builder()
                .code("INVENTORY_INACTIVE").severity("BLOCKER").message("Inventory item must be active").build();
        MarketplaceListingReadinessIssue price = MarketplaceListingReadinessIssue.builder()
                .code("INVALID_UNIT_PRICE").severity("BLOCKER").message("Price must be positive").build();

        ResponseEntity<MarketplaceListingBlockedResponse> response = advice.marketplaceListingBlockedHandler(
                new MarketplaceListingBlockedException("Marketplace listing draft was not created", List.of(inactive, price)));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("Marketplace listing draft was not created");
        assertThat(response.getBody().getBlockers()).containsExactly(inactive, price);
    }

    @Test
    void catalogLinkRuleReturnsConflictWithTheReason() {
        ResponseEntity<ApiErrorResponse> response = advice.catalogLinkRuleHandler(
                new io.legohunter.data.dao.CatalogLinkRuleException("Item 202 has no link to catalog item 9, so that link cannot be made primary"));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getErrors()).singleElement()
                .satisfies(error -> {
                    assertThat(error.getCode()).isEqualTo("CATALOG_LINK_RULE");
                    assertThat(error.getMessage()).contains("has no link to catalog item 9");
                });
    }

    @Test
    void validationExceptionReturnsStructuredBusinessRuleError() {
        ResponseEntity<ApiErrorResponse> response = advice.validationExceptionHandler(new ValidationException("Nope"), null);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("Business rule validation failed");
        assertThat(response.getBody().getErrors()).singleElement()
                .satisfies(error -> {
                    assertThat(error.getCode()).isEqualTo("BUSINESS_RULE");
                    assertThat(error.getMessage()).isEqualTo("Nope");
                });
    }

    @Test
    void dataIntegrityViolationReturnsConflictInsteadOfServerError() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException(
                "Error updating database",
                new SQLIntegrityConstraintViolationException("Column 'is_retain' cannot be null"));

        ResponseEntity<ApiErrorResponse> response = advice.dataIntegrityViolationHandler(failure);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("Request conflicts with a database constraint");
        assertThat(response.getBody().getErrors()).singleElement()
                .satisfies(error -> {
                    assertThat(error.getCode()).isEqualTo("DATA_INTEGRITY");
                    // The database's own wording stays in the log, not the response.
                    assertThat(error.getMessage()).doesNotContain("is_retain");
                });
    }

    @Test
    void notFoundExceptionReturnsStructuredNotFoundError() {
        ResponseEntity<ApiErrorResponse> response = advice.notFoundExceptionHandler(new NotFoundException("Missing row"), null);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("Resource not found");
        assertThat(response.getBody().getErrors()).singleElement()
                .satisfies(error -> {
                    assertThat(error.getCode()).isEqualTo("NOT_FOUND");
                    assertThat(error.getMessage()).isEqualTo("Missing row");
                });
    }

    @Test
    void methodArgumentNotValidReturnsFieldAndObjectErrors() throws Exception {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "request");
        bindingResult.addError(new FieldError("request", "inventoryItems[0].itemNumber", "Required"));
        bindingResult.addError(new ObjectError("request", "Platform mismatch"));

        ResponseEntity<ApiErrorResponse> response = advice.handleValidationExceptions(
                new MethodArgumentNotValidException(methodParameter(), bindingResult));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("Request validation failed");
        assertThat(response.getBody().getErrors())
                .extracting(error -> error.getField() + ":" + error.getMessage())
                .containsExactly("inventoryItems[0].itemNumber:Required", "request:Platform mismatch");
    }

    @Test
    void constraintViolationReturnsStructuredErrors() {
        ConstraintViolation<?> violation = mock(ConstraintViolation.class);
        Path path = mock(Path.class);
        when(path.toString()).thenReturn("addItemInventory.arg0.payments");
        when(violation.getPropertyPath()).thenReturn(path);
        when(violation.getMessage()).thenReturn("must not be empty");

        ResponseEntity<ApiErrorResponse> response = advice.handleConstraintViolationException(new ConstraintViolationException(Set.of(violation)));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getErrors()).singleElement()
                .satisfies(error -> {
                    assertThat(error.getField()).isEqualTo("addItemInventory.arg0.payments");
                    assertThat(error.getMessage()).isEqualTo("must not be empty");
                    assertThat(error.getCode()).isEqualTo("CONSTRAINT_VIOLATION");
                });
    }

    private MethodParameter methodParameter() throws Exception {
        Method method = getClass().getDeclaredMethod("handler", Object.class);
        return new MethodParameter(method, 0);
    }

    @SuppressWarnings("unused")
    private void handler(Object request) {
    }
}
