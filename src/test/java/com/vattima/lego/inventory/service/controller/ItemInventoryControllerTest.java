package com.vattima.lego.inventory.service.controller;

import com.vattima.lego.inventory.service.dto.CatalogLinkReplacementRequest;
import java.util.List;
import io.legohunter.data.dto.ItemInventorySeedSource;
import com.vattima.lego.inventory.service.api.ItemInventoryService;
import com.vattima.lego.inventory.service.api.MarketplaceListingService;
import com.vattima.lego.inventory.service.dto.AddItemInventoryRequest;
import com.vattima.lego.inventory.service.dto.AddItemInventoryResponse;
import com.vattima.lego.inventory.service.dto.InventoryDetailsUpdateRequest;
import com.vattima.lego.inventory.service.dto.InventorySearchResponse;
import com.vattima.lego.inventory.service.dto.InventoryStateUpdateRequest;
import com.vattima.lego.inventory.service.dto.MarketplaceListingDraftResponse;
import com.vattima.lego.inventory.service.dto.MarketplaceListingReadinessResponse;
import com.vattima.lego.inventory.service.dto.SaleIntentUpdateRequest;
import io.legohunter.data.dao.ItemInventoryDao;
import io.legohunter.data.dto.ItemInventory;
import io.legohunter.data.dto.ItemInventorySearchCriteria;
import io.legohunter.data.dto.Transactions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ItemInventoryControllerTest {
    @Mock
    private ItemInventoryService itemInventoryService;

    @Mock
    private ItemInventoryDao itemInventoryDao;

    @Mock
    private MarketplaceListingService marketplaceListingService;

    @Test
    void findSeedSourcesPassesTheFiltersThrough() {
        ItemInventorySeedSource seedSource = ItemInventorySeedSource.builder().itemInventoryId(955).sourceKey("28").build();
        when(itemInventoryService.findSeedSources("LEGO_PROD_LEGACY", "run-1")).thenReturn(List.of(seedSource));

        ResponseEntity<List<ItemInventorySeedSource>> response = controller().findSeedSources("LEGO_PROD_LEGACY", "run-1");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsExactly(seedSource);
    }

    @Test
    void findAllReturnsInventoryRows() {
        ItemInventory itemInventory = new ItemInventory();
        itemInventory.setItemInventoryId(1);
        when(itemInventoryDao.findAll()).thenReturn(Set.of(itemInventory));

        ResponseEntity<Set<ItemInventory>> response = controller().findAll();

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsExactly(itemInventory);
    }

    @Test
    void findByUuidReturnsInventoryWhenPresent() {
        ItemInventory itemInventory = new ItemInventory();
        itemInventory.setUuid("inventory-uuid");
        when(itemInventoryDao.findByUuid("inventory-uuid")).thenReturn(Optional.of(itemInventory));

        ResponseEntity<ItemInventory> response = controller().findByUuid("inventory-uuid");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(itemInventory);
    }

    @Test
    void findByUuidReturnsNotFoundWhenMissing() {
        when(itemInventoryDao.findByUuid("missing")).thenReturn(Optional.empty());

        ResponseEntity<ItemInventory> response = controller().findByUuid("missing");

        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void findByItemInventoryIdReturnsInventoryWhenPresent() {
        ItemInventory itemInventory = new ItemInventory();
        itemInventory.setItemInventoryId(1);
        when(itemInventoryDao.findByItemInventoryId(1)).thenReturn(Optional.of(itemInventory));

        ResponseEntity<ItemInventory> response = controller().findByUuid(1);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(itemInventory);
    }

    @Test
    void findByItemInventoryIdReturnsNotFoundWhenMissing() {
        when(itemInventoryDao.findByItemInventoryId(99)).thenReturn(Optional.empty());

        ResponseEntity<ItemInventory> response = controller().findByUuid(99);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void addItemInventoryDelegatesToService() {
        AddItemInventoryRequest request = AddItemInventoryRequest.builder().build();
        AddItemInventoryResponse serviceResponse = AddItemInventoryResponse.builder()
                .transaction(Transactions.builder().transactionId(101L).build())
                .build();
        when(itemInventoryService.addItemInventory(request)).thenReturn(serviceResponse);

        ResponseEntity<AddItemInventoryResponse> response = controller().addItemInventory(request);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(serviceResponse);
        verify(itemInventoryService).addItemInventory(request);
    }

    @Test
    void findMarketplaceListingsDelegatesToService() {
        MarketplaceListingDraftResponse serviceResponse = MarketplaceListingDraftResponse.builder().build();
        when(marketplaceListingService.findByItemInventoryId(202)).thenReturn(Set.of(serviceResponse));

        ResponseEntity<Set<MarketplaceListingDraftResponse>> response = controller().findMarketplaceListings(202);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsExactly(serviceResponse);
        verify(marketplaceListingService).findByItemInventoryId(202);
    }

    @Test
    void evaluateMarketplaceReadinessDelegatesToService() {
        MarketplaceListingReadinessResponse serviceResponse = MarketplaceListingReadinessResponse.builder()
                .itemInventoryId(202)
                .marketplaceCode("BRICKLINK")
                .build();
        when(marketplaceListingService.evaluateReadiness(202, "BRICKLINK")).thenReturn(serviceResponse);

        ResponseEntity<MarketplaceListingReadinessResponse> response = controller()
                .evaluateMarketplaceReadiness(202, "BRICKLINK");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(serviceResponse);
        verify(marketplaceListingService).evaluateReadiness(202, "BRICKLINK");
    }

    @Test
    void searchAcceptsCriteriaBodyAndDelegatesToService() {
        InventorySearchResponse serviceResponse = InventorySearchResponse.builder().total(1).limit(25).offset(5).build();
        ItemInventorySearchCriteria criteria = ItemInventorySearchCriteria.builder()
                .itemNumber("6390-1")
                .description("Main Street")
                .boxNumber(12)
                .inventoryStateCode("AVAILABLE")
                .saleIntentCode("KEEP")
                .active(true)
                .newOrUsed("U")
                .completeness("C")
                .itemConditionCode("VG")
                .boxConditionCode("G")
                .instructionsConditionCode("E")
                .transactionDateFrom(java.time.LocalDate.parse("2026-01-01"))
                .transactionDateTo(java.time.LocalDate.parse("2026-12-31"))
                .limit(25)
                .offset(5)
                .build();
        when(itemInventoryService.searchInventory(criteria)).thenReturn(serviceResponse);

        ResponseEntity<InventorySearchResponse> response = controller().search(criteria);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(serviceResponse);
        verify(itemInventoryService).searchInventory(criteria);
    }

    @Test
    void searchAllowsMissingBodyForDefaultSearch() {
        InventorySearchResponse serviceResponse = InventorySearchResponse.builder().total(0).limit(100).offset(0).build();
        when(itemInventoryService.searchInventory(null)).thenReturn(serviceResponse);

        ResponseEntity<InventorySearchResponse> response = controller().search(null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(serviceResponse);
        verify(itemInventoryService).searchInventory(null);
    }

    @Test
    void updateDetailsDelegatesToService() {
        InventoryDetailsUpdateRequest request = InventoryDetailsUpdateRequest.builder().boxNumber(12).build();
        ItemInventory inventory = new ItemInventory();
        when(itemInventoryService.updateInventoryDetails(202, request)).thenReturn(inventory);

        ResponseEntity<ItemInventory> response = controller().updateDetails(202, request);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(inventory);
    }

    @Test
    void updateStateDelegatesToService() {
        InventoryStateUpdateRequest request = InventoryStateUpdateRequest.builder().inventoryStateCode("SOLD").build();
        ItemInventory inventory = new ItemInventory();
        when(itemInventoryService.updateInventoryState(202, request)).thenReturn(inventory);

        ResponseEntity<ItemInventory> response = controller().updateState(202, request);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(inventory);
    }

    @Test
    void makeCatalogLinkPrimaryDelegatesToService() {
        ItemInventory inventory = new ItemInventory();
        when(itemInventoryService.makeCatalogLinkPrimary(202, 9)).thenReturn(inventory);

        ResponseEntity<ItemInventory> response = controller().makeCatalogLinkPrimary(202, 9);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(inventory);
    }

    @Test
    void replaceCatalogLinkDelegatesToService() {
        ItemInventory inventory = new ItemInventory();
        when(itemInventoryService.replaceCatalogLink(981, 1771, 142344)).thenReturn(inventory);

        ResponseEntity<ItemInventory> response = controller().replaceCatalogLink(981, 1771,
                CatalogLinkReplacementRequest.builder().externalCatalogItemId(142344).build());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(inventory);
    }

    @Test
    void updateSaleIntentDelegatesToService() {
        SaleIntentUpdateRequest request = SaleIntentUpdateRequest.builder().saleIntentCode("UNDECIDED").build();
        ItemInventory inventory = new ItemInventory();
        when(itemInventoryService.updateSaleIntent(202, request)).thenReturn(inventory);

        ResponseEntity<ItemInventory> response = controller().updateSaleIntent(202, request);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isSameAs(inventory);
    }

    private ItemInventoryController controller() {
        return new ItemInventoryController(itemInventoryService, marketplaceListingService, itemInventoryDao);
    }
}
