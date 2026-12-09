package com.vattima.lego.inventory.service.controller;

import com.vattima.lego.inventory.service.api.LegoWoodenToyCatalogService;
import com.vattima.lego.inventory.service.api.WoodenToyBricklinkPairService;
import com.vattima.lego.inventory.service.dto.WoodenToyEntryRequest;
import com.vattima.lego.inventory.service.dto.WoodenToyEntryResponse;
import com.vattima.lego.inventory.service.exception.ValidationException;
import com.vattima.lego.inventory.service.logging.LogExecution;
import io.legohunter.data.dto.LegoWoodenToyCatalogItemImage;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/**
 * Custom entries of the wooden toys catalog, and custom pictures on any entry. The search of the catalog is
 * {@code GET /api/v1/items/lego-wooden-toys} in {@link ExternalItemController}.
 *
 * <p>Pictures belong to LEGO or to whoever made them. They are served here for the owner's own use and are
 * never published.
 */
@RestController
@RequestMapping("/api/v1/items/lego-wooden-toys")
@RequiredArgsConstructor
public class LegoWoodenToyCatalogController {
    private final LegoWoodenToyCatalogService legoWoodenToyCatalogService;
    private final WoodenToyBricklinkPairService woodenToyBricklinkPairService;

    /** One entry in full, with the BrickLink items offered for it. */
    @GetMapping("/{externalCatalogItemId}")
    @LogExecution
    public ResponseEntity<WoodenToyEntryResponse> findEntry(@PathVariable Integer externalCatalogItemId) {
        WoodenToyEntryResponse entry = legoWoodenToyCatalogService.findEntry(externalCatalogItemId);
        entry.setBricklinkCandidates(woodenToyBricklinkPairService.findCandidates(externalCatalogItemId));
        return ResponseEntity.ok(entry);
    }

    /** Adds a custom entry: 201 with the entry. A key that is already used is a 409. */
    @PostMapping
    @LogExecution
    public ResponseEntity<WoodenToyEntryResponse> createCustomEntry(@Valid @RequestBody WoodenToyEntryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(legoWoodenToyCatalogService.createCustomEntry(request));
    }

    /** Replaces the fields of a custom entry. One of LEGO's entries is a 409. */
    @PutMapping("/{externalCatalogItemId}")
    @LogExecution
    public ResponseEntity<WoodenToyEntryResponse> updateCustomEntry(
            @PathVariable Integer externalCatalogItemId,
            @Valid @RequestBody WoodenToyEntryRequest request) {
        return ResponseEntity.ok(legoWoodenToyCatalogService.updateCustomEntry(externalCatalogItemId, request));
    }

    @GetMapping("/{externalCatalogItemId}/images")
    @LogExecution
    public ResponseEntity<List<LegoWoodenToyCatalogItemImage>> findImages(@PathVariable Integer externalCatalogItemId) {
        return ResponseEntity.ok(legoWoodenToyCatalogService.findImages(externalCatalogItemId));
    }

    /** The picture itself, with its media type. */
    @GetMapping("/{externalCatalogItemId}/images/{imageId}")
    public ResponseEntity<byte[]> findImageBytes(@PathVariable Integer externalCatalogItemId,
                                                 @PathVariable Long imageId) {
        LegoWoodenToyCatalogItemImage image = legoWoodenToyCatalogService.findImageWithBytes(externalCatalogItemId, imageId);
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(image.getContentType());
        } catch (RuntimeException e) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        return ResponseEntity.ok()
                .contentType(mediaType)
                .cacheControl(CacheControl.noStore())
                .body(image.getImage());
    }

    /**
     * Adds a custom picture to an entry, LEGO's or custom, as a multipart form: {@code file} is the picture,
     * {@code sourceNote} says who made or posted it and where, {@code sourceUrl} is optional. 201 with the
     * picture's description. A picture the entry already holds is a 409.
     */
    @PostMapping(path = "/{externalCatalogItemId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<LegoWoodenToyCatalogItemImage> addCustomImage(
            @PathVariable Integer externalCatalogItemId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "sourceNote", required = false) String sourceNote,
            @RequestParam(name = "sourceUrl", required = false) String sourceUrl) {
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ValidationException("The picture file could not be read");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(legoWoodenToyCatalogService.addCustomImage(
                externalCatalogItemId, bytes, file.getOriginalFilename(), sourceUrl, sourceNote));
    }

    /** Removes a custom picture: 204. One of LEGO's pictures is a 409. */
    @DeleteMapping("/{externalCatalogItemId}/images/{imageId}")
    @LogExecution
    public ResponseEntity<Void> removeCustomImage(@PathVariable Integer externalCatalogItemId,
                                                  @PathVariable Long imageId) {
        legoWoodenToyCatalogService.removeCustomImage(externalCatalogItemId, imageId);
        return ResponseEntity.noContent().build();
    }
}
