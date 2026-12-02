package com.vattima.lego.inventory.service.advice;

import com.vattima.lego.inventory.service.dto.ApiErrorResponse;
import com.vattima.lego.inventory.service.dto.ApiValidationError;
import com.vattima.lego.inventory.service.exception.CatalogEntryRuleException;
import com.vattima.lego.inventory.service.exception.DuplicatePartyException;
import com.vattima.lego.inventory.service.exception.NotFoundException;
import com.vattima.lego.inventory.service.dto.MarketplaceListingBlockedResponse;
import com.vattima.lego.inventory.service.exception.MarketplaceListingBlockedException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.CatalogLinkRuleException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.ObjectError;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.List;
import java.util.Set;

@Slf4j
@ControllerAdvice
public class ItemInventoryControllerAdvice {
    @ExceptionHandler(ValidationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ResponseEntity<ApiErrorResponse> validationExceptionHandler(ValidationException e, WebRequest request) {
        return ResponseEntity.badRequest().body(ApiErrorResponse.builder()
                .message("Business rule validation failed")
                .errors(List.of(ApiValidationError.builder()
                        .message(e.getMessage())
                        .code("BUSINESS_RULE")
                        .build()))
                .build());
    }

    /**
     * A marketplace listing action that blockers stopped: 400 with one entry per blocker, each with its own
     * code and message. Nothing was written.
     */
    @ExceptionHandler(MarketplaceListingBlockedException.class)
    public ResponseEntity<MarketplaceListingBlockedResponse> marketplaceListingBlockedHandler(
            MarketplaceListingBlockedException e) {
        return ResponseEntity.badRequest().body(MarketplaceListingBlockedResponse.builder()
                .message(e.getMessage())
                .blockers(e.getBlockers())
                .build());
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ResponseEntity<ApiErrorResponse> notFoundExceptionHandler(NotFoundException e, WebRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiErrorResponse.builder()
                .message("Resource not found")
                .errors(List.of(ApiValidationError.builder()
                        .message(e.getMessage())
                        .code("NOT_FOUND")
                        .build()))
                .build());
    }

    /**
     * A change to an item's catalog links that would leave it with two primary links, or with none:
     * 409 with the reason. Nothing was written.
     */
    @ExceptionHandler(CatalogLinkRuleException.class)
    public ResponseEntity<ApiErrorResponse> catalogLinkRuleHandler(CatalogLinkRuleException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiErrorResponse.builder()
                .message("Request conflicts with the item's catalog links")
                .errors(List.of(ApiValidationError.builder()
                        .message(e.getMessage())
                        .code("CATALOG_LINK_RULE")
                        .build()))
                .build());
    }

    /**
     * A change to a catalog entry or its pictures that the catalog's rules refuse: 409 with the reason.
     * Nothing was written.
     */
    @ExceptionHandler(CatalogEntryRuleException.class)
    public ResponseEntity<ApiErrorResponse> catalogEntryRuleHandler(CatalogEntryRuleException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiErrorResponse.builder()
                .message("Request conflicts with the catalog's rules")
                .errors(List.of(ApiValidationError.builder()
                        .message(e.getMessage())
                        .code("CATALOG_ENTRY_RULE")
                        .build()))
                .build());
    }

    /** An upload larger than the service accepts: 413. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiErrorResponse> uploadTooLargeHandler(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(ApiErrorResponse.builder()
                .message("Upload is too large")
                .errors(List.of(ApiValidationError.builder()
                        .message("The uploaded file is larger than this service accepts")
                        .code("UPLOAD_TOO_LARGE")
                        .build()))
                .build());
    }

    /** A new party matches existing ones: 409, with one error per matching party. */
    @ExceptionHandler(DuplicatePartyException.class)
    public ResponseEntity<ApiErrorResponse> duplicatePartyHandler(DuplicatePartyException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiErrorResponse.builder()
                .message(e.getMessage())
                .errors(e.getMatches())
                .build());
    }

    /**
     * A row the database refuses (a NOT NULL, unique or foreign-key constraint) is a request the
     * service failed to validate, not a server crash: answer 409 with a generic message and log the
     * database's reason, rather than letting it surface as a 500.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> dataIntegrityViolationHandler(DataIntegrityViolationException e) {
        log.warn("Request rejected by a database constraint: {}", e.getMostSpecificCause().getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiErrorResponse.builder()
                .message("Request conflicts with a database constraint")
                .errors(List.of(ApiValidationError.builder()
                        .message("The data could not be saved because it violates a database constraint")
                        .code("DATA_INTEGRITY")
                        .build()))
                .build());
    }

    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationExceptions(
            MethodArgumentNotValidException ex) {
        List<ApiValidationError> errors = ex.getBindingResult().getAllErrors().stream()
                .map(this::toValidationError)
                .toList();
        return new ResponseEntity<>(ApiErrorResponse.builder()
                .message("Request validation failed")
                .errors(errors)
                .build(), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleConstraintViolationException(ConstraintViolationException ex) {
        List<ApiValidationError> errors;
        Set<ConstraintViolation<?>> violations = ex.getConstraintViolations();
        errors = violations.stream()
                .map(violation -> ApiValidationError.builder()
                        .field(violation.getPropertyPath().toString())
                        .message(violation.getMessage())
                        .code("CONSTRAINT_VIOLATION")
                        .build())
                .toList();
        return new ResponseEntity<>(ApiErrorResponse.builder()
                .message("Request validation failed")
                .errors(errors)
                .build(), HttpStatus.BAD_REQUEST);
    }

    private ApiValidationError toValidationError(ObjectError error) {
        String field = error instanceof FieldError fieldError ? fieldError.getField() : error.getObjectName();
        return ApiValidationError.builder()
                .field(field)
                .message(error.getDefaultMessage())
                .code(error.getCode())
                .build();
    }
}
