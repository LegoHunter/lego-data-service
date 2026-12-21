package com.vattima.lego.inventory.service.impl;

import com.vattima.lego.inventory.service.api.TransactionService;
import com.vattima.lego.inventory.service.dto.AddTransactionRequest;
import com.vattima.lego.inventory.service.dto.AddTransactionResponse;
import com.vattima.lego.inventory.service.dto.ItemInventoryRequest;
import com.vattima.lego.inventory.service.exception.CompletenessNotFoundException;
import com.vattima.lego.inventory.service.exception.ConditionCodeNotFoundException;
import com.vattima.lego.inventory.service.exception.NewOrUsedNotFoundException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import com.vattima.lego.inventory.service.validation.CatalogIdentityResolver;
import com.vattima.lego.inventory.service.validation.PriceStatusRule;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import io.legohunter.data.dao.*;
import io.legohunter.data.dto.*;
import io.legohunter.data.enums.CurrencyCode;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static io.legohunter.data.dto.ExternalService.Service.BRICKLINK;

@Component
@RequiredArgsConstructor
@Validated
@Slf4j
public class TransactionServiceImpl implements TransactionService {
    private static final String COST_TYPE_PRICE = "PRICE";

    private final ConditionDao conditionDao;
    private final ExternalCatalogItemDao externalCatalogItemDao;
    private final ItemInventoryDao itemInventoryDao;
    private final ItemInventoryExternalCatalogItemDao itemInventoryExternalCatalogItemDao;
    private final TransactionPlatformDao transactionPlatformDao;
    private final TransactionsDao transactionsDao;
    private final TransactionItemDao transactionItemDao;
    private final TransactionCostDao transactionCostDao;
    private final PriceStatusDao priceStatusDao;

    @Override
    public AddTransactionResponse addTransaction(@Valid AddTransactionRequest addTransactionRequest) {
        log.info("Add transaction request: {}", addTransactionRequest);
        addTransactionRequest.getTransactionItems()
                .forEach(transactionItemRequest -> requireBricklinkIdentity(transactionItemRequest.getItemInventory()));

        // Get transactionPlatformId.
        Integer transactionPlatformId = transactionPlatformDao.findTransactionPlatformByName(addTransactionRequest.getPlatformName())
                .map(TransactionPlatform::getTransactionPlatformId)
                .orElseThrow(RuntimeException::new);

        // Insert Transaction.
        Transactions transactions = Transactions.builder()
                .transactionDate(addTransactionRequest.getTransactionDate())
                .fromPartyId(addTransactionRequest.getFromPartyId())
                .toPartyId(addTransactionRequest.getToPartyId())
                .notes(addTransactionRequest.getNotes())
                .transactionPlatformId(transactionPlatformId)
                .transactionOrderId(addTransactionRequest.getOrderId())
                .build();
        transactionsDao.insert(transactions);

        // Insert Transaction Costs.
        transactionCostDao.setTransactionCosts(transactions.getTransactionId(),
                addTransactionRequest.getCosts()
                        .stream()
                        .map(costRequest ->
                                TransactionCost.builder()
                                        .transactionId(transactions.getTransactionId())
                                        .costTypeCode(costRequest.getCostTypeCode())
                                        .amount(costRequest.getAmount().doubleValue())
                                        .currencyCode(CurrencyCode.valueOf(costRequest.getCurrencyCode()))
                                        .notes(costRequest.getNotes())
                                        .build()
                        ).toList());

        // Insert ItemInventory.
        addTransactionRequest.getTransactionItems()
                .forEach(transactionItemRequest -> {
                    ItemInventoryRequest itemInventoryRequest = transactionItemRequest.getItemInventory();

                    // Determine if Item exists or will be inserted.
                    ExternalCatalogItem externalCatalogItem = CatalogIdentityResolver.findCatalogItem(
                            externalCatalogItemDao, BRICKLINK.getExternalServiceId(), itemInventoryRequest.getItemTypeCode(),
                            itemInventoryRequest.getItemNumber(), "itemNumber", "itemTypeCode").orElseThrow(RuntimeException::new);

                    // Find Conditions
                    Integer itemConditionId = conditionDao.findByConditionCode(itemInventoryRequest.getItemConditionCode()).map(Condition::getConditionId).orElse(null);
                    Integer boxConditionId = conditionDao.findByConditionCode(itemInventoryRequest.getBoxConditionCode()).map(Condition::getConditionId).orElse(null);
                    Integer instructionsConditionId = conditionDao.findByConditionCode(itemInventoryRequest.getInstructionsConditionCode()).map(Condition::getConditionId).orElse(null);

                    // Insert ItemInventory.
                    ItemInventory itemInventory = toItemInventory(itemInventoryRequest, itemConditionId, boxConditionId, instructionsConditionId);
                    // The item and its line get the same price status. This path does not require a PRICE cost:
                    // a line without one has no price, and says so.
                    boolean hasPrice = transactionItemRequest.getCosts() != null && transactionItemRequest.getCosts().stream()
                            .anyMatch(costRequest -> COST_TYPE_PRICE.equals(costRequest.getCostTypeCode()));
                    String priceStatusCode = PriceStatusRule.resolve(priceStatusDao, itemInventoryRequest.getPriceStatusCode(), hasPrice);
                    itemInventory.setPriceStatusCode(priceStatusCode);
                    itemInventoryDao.insert(itemInventory);

                    itemInventoryExternalCatalogItemDao.insert(ItemInventoryExternalCatalogItem.builder()
                            .externalCatalogItemId(externalCatalogItem.getExternalCatalogItemId())
                            .itemInventoryId(itemInventory.getItemInventoryId())
                            .primary(true)
                            .build());

                    // Insert TransactionItem.
                    TransactionItem transactionItem = TransactionItem.builder()
                            .transactionId(transactions.getTransactionId())
                            .itemInventoryId(itemInventory.getItemInventoryId())
                            .transactionTypeCode(transactionItemRequest.getTransactionTypeCode())
                            .notes(transactionItemRequest.getNotes())
                            .priceStatusCode(priceStatusCode)
                            .build();
                    transactionItemDao.insert(transactionItem);

                    // Insert TransactionItem Costs
                    // Insert Transaction Costs.
                    transactionCostDao.setTransactionItemCosts(transactionItem.getTransactionItemId(),
                            transactionItemRequest.getCosts()
                                    .stream()
                                    .map(costRequest -> TransactionItemCost.builder()
                                            .costTypeCode(costRequest.getCostTypeCode())
                                            .currencyCode(costRequest.getCurrencyCode())
                                            .amount(costRequest.getAmount().doubleValue())
                                            .notes(costRequest.getNotes())
                                            .build()
                                    ).toList());
                });

        return AddTransactionResponse.builder()
                .transactionId(transactions.getTransactionId())
                .build();
    }

    /**
     * This older intake path records items identified by a BrickLink item only, on purpose. An item
     * identified by another catalog, or one with a second catalog link, goes through
     * {@code POST /api/v1/inventory}.
     */
    private void requireBricklinkIdentity(ItemInventoryRequest itemInventoryRequest) {
        boolean namesAnotherCatalog = itemInventoryRequest.getExternalCatalogItemId() != null
                || CatalogIdentityResolver.catalogOf(itemInventoryRequest.getCatalogServiceCode()) != BRICKLINK
                || !isBlank(itemInventoryRequest.getSecondaryBricklinkItemNumber())
                || !isBlank(itemInventoryRequest.getSecondaryBricklinkItemTypeCode());
        if (namesAnotherCatalog) {
            throw new ValidationException("This intake path records BrickLink items only; "
                    + "use POST /api/v1/inventory for an item identified by another catalog");
        }
        if (isBlank(itemInventoryRequest.getItemNumber())) {
            throw new ValidationException("itemNumber is required");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private ItemInventory toItemInventory(
            ItemInventoryRequest itemInventoryRequest,
            Integer itemConditionId,
            Integer boxConditionId,
            Integer instructionsConditionId) {
        ItemInventory itemInventory = new ItemInventory();
        itemInventory.setUuid(UUID.randomUUID().toString());
        itemInventory.setBoxNumber(itemInventoryRequest.getBoxNumber());
        itemInventory.setDescription(itemInventoryRequest.getDescription());
        itemInventory.setActive(itemInventoryRequest.getActive());
        itemInventory.setForSale(false);
        itemInventory.setInventoryStateCode("AVAILABLE");
        itemInventory.setInventoryStateChangedAt(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC));
        itemInventory.setSaleIntentCode("KEEP");
        itemInventory.setSaleIntentUpdatedAt(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC));
        itemInventory.setSaleIntentNote("Defaulted by acquisition intake");
        itemInventory.setNewOrUsed(itemInventoryRequest.getNewOrUsed());
        itemInventory.setCompleteness(itemInventoryRequest.getCompleteness());
        itemInventory.setItemConditionId(itemConditionId);
        itemInventory.setBoxConditionId(boxConditionId);
        itemInventory.setInstructionsConditionId(instructionsConditionId);
        itemInventory.setSealed(itemInventoryRequest.getSealed());
        itemInventory.setBuiltOnce(itemInventoryRequest.getBuiltOnce());
        return itemInventory;
    }

    private void validateAndSetCondition(final String conditionCode, final Consumer<Integer> consumer) {
        Optional.ofNullable(conditionCode)
                .flatMap(conditionDao::findByConditionCode)
                .ifPresentOrElse(condition -> consumer.accept(condition.getConditionId()),
                        () -> {
                            throw new ConditionCodeNotFoundException(conditionCode);
                        });
    }

    private void validateAndSetNewOrUsed(final String newOrUsed, final Consumer<String> consumer) {
        if (List.of("N", "U").contains(newOrUsed)) {
            consumer.accept(newOrUsed);
        } else {
            throw new NewOrUsedNotFoundException(newOrUsed);
        }
    }

    private void validateAndSetCompleteness(final String completeness, final Consumer<String> consumer) {
        if (List.of("C", "I").contains(completeness)) {
            consumer.accept(completeness);
        } else {
            throw new CompletenessNotFoundException(completeness);
        }
    }
}
