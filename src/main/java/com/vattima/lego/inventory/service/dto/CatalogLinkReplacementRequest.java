package com.vattima.lego.inventory.service.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Names the catalog item that takes the place of one of an item's secondary catalog links. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CatalogLinkReplacementRequest {
    /** The catalog item the link points at afterwards. Same catalog as the one it replaces. */
    @NotNull
    private Integer externalCatalogItemId;
}
