package com.vattima.lego.inventory.service.impl;

import com.vattima.lego.inventory.service.api.LegoWoodenToyCatalogService;
import com.vattima.lego.inventory.service.dto.WoodenToyEntryRequest;
import com.vattima.lego.inventory.service.dto.WoodenToyEntryResponse;
import com.vattima.lego.inventory.service.exception.CatalogEntryRuleException;
import com.vattima.lego.inventory.service.exception.NotFoundException;
import com.vattima.lego.inventory.service.exception.ValidationException;
import io.legohunter.data.dao.ExternalCatalogItemDao;
import io.legohunter.data.dao.LegoWoodenToyCatalogDao;
import io.legohunter.data.dto.ExternalCatalogItem;
import io.legohunter.data.dto.ExternalService;
import io.legohunter.data.dto.LegoWoodenToyCatalogItem;
import io.legohunter.data.dto.LegoWoodenToyCatalogItemImage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Custom wooden toys catalog entries and custom pictures.
 *
 * <ul>
 *   <li>A custom entry is a catalog item of the LEGO service with item type {@code W}, like one of LEGO's, with
 *       entry source {@code CUSTOM}, no lego.com address and no stable id. A capture load never changes it.</li>
 *   <li>Only a custom entry can be edited, and only a custom picture can be removed.</li>
 *   <li>A custom picture can be added to any entry. It is stored byte for byte, after the pictures the entry
 *       already has. The same bytes are not stored twice for one entry.</li>
 * </ul>
 */
@Service
public class LegoWoodenToyCatalogServiceImpl implements LegoWoodenToyCatalogService {
    private static final int LEGO_SERVICE = ExternalService.Service.LEGO.getExternalServiceId();
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(\\d{4})(?!\\d)");
    private static final Pattern LEADING_DIGITS = Pattern.compile("^(\\d{1,3})(?!\\d)(.*)$");
    private static final int MAX_FILE_NAME_LENGTH = 255;
    private static final int MAX_SOURCE_LENGTH = 500;
    private static final Map<String, String> CONTENT_TYPES = Map.of(
            "jpeg", "image/jpeg",
            "jpg", "image/jpeg",
            "png", "image/png",
            "gif", "image/gif",
            "bmp", "image/bmp");

    private final ExternalCatalogItemDao externalCatalogItemDao;
    private final LegoWoodenToyCatalogDao legoWoodenToyCatalogDao;
    private final long maxCustomPictureBytes;

    public LegoWoodenToyCatalogServiceImpl(
            ExternalCatalogItemDao externalCatalogItemDao,
            LegoWoodenToyCatalogDao legoWoodenToyCatalogDao,
            @Value("${lego.wooden-toys.max-custom-picture-bytes:20971520}") long maxCustomPictureBytes
    ) {
        this.externalCatalogItemDao = externalCatalogItemDao;
        this.legoWoodenToyCatalogDao = legoWoodenToyCatalogDao;
        this.maxCustomPictureBytes = maxCustomPictureBytes;
    }

    @Override
    @Transactional(readOnly = true)
    public WoodenToyEntryResponse findEntry(Integer externalCatalogItemId) {
        LegoWoodenToyCatalogItem detail = detail(externalCatalogItemId);
        ExternalCatalogItem catalogItem = externalCatalogItemDao.findByExternalCatalogItemId(externalCatalogItemId)
                .orElseThrow(() -> notFound(externalCatalogItemId));
        return toResponse(catalogItem, detail, legoWoodenToyCatalogDao.findImages(externalCatalogItemId));
    }

    @Override
    @Transactional
    public WoodenToyEntryResponse createCustomEntry(WoodenToyEntryRequest request) {
        requireKeyFree(request.getExternalItemKey(), null);
        ExternalCatalogItem catalogItem = externalCatalogItemDao.insert(catalogItem(request));
        Integer id = catalogItem.getExternalCatalogItemId();
        LegoWoodenToyCatalogItem detail = legoWoodenToyCatalogDao.upsertItem(detail(id, request));
        return toResponse(catalogItem, detail, List.of());
    }

    @Override
    @Transactional
    public WoodenToyEntryResponse updateCustomEntry(Integer externalCatalogItemId, WoodenToyEntryRequest request) {
        LegoWoodenToyCatalogItem stored = detail(externalCatalogItemId);
        if (!LegoWoodenToyCatalogItem.SOURCE_CUSTOM.equals(stored.getEntrySource())) {
            throw new CatalogEntryRuleException(("Wooden toys catalog entry %d is one of LEGO's entries. "
                    + "Only a custom entry can be edited").formatted(externalCatalogItemId));
        }
        requireKeyFree(request.getExternalItemKey(), externalCatalogItemId);
        ExternalCatalogItem catalogItem = catalogItem(request);
        catalogItem.setExternalCatalogItemId(externalCatalogItemId);
        externalCatalogItemDao.update(catalogItem);
        LegoWoodenToyCatalogItem detail = legoWoodenToyCatalogDao.upsertItem(detail(externalCatalogItemId, request));
        return toResponse(catalogItem, detail, legoWoodenToyCatalogDao.findImages(externalCatalogItemId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<LegoWoodenToyCatalogItemImage> findImages(Integer externalCatalogItemId) {
        detail(externalCatalogItemId);
        return legoWoodenToyCatalogDao.findImages(externalCatalogItemId);
    }

    @Override
    @Transactional(readOnly = true)
    public LegoWoodenToyCatalogItemImage findImageWithBytes(Integer externalCatalogItemId, Long imageId) {
        return legoWoodenToyCatalogDao.findImageWithBytes(imageId)
                .filter(image -> externalCatalogItemId.equals(image.getExternalCatalogItemId()))
                .orElseThrow(() -> imageNotFound(externalCatalogItemId, imageId));
    }

    @Override
    @Transactional
    public LegoWoodenToyCatalogItemImage addCustomImage(Integer externalCatalogItemId, byte[] bytes, String fileName,
                                                        String sourceUrl, String sourceNote) {
        detail(externalCatalogItemId);
        if (bytes == null || bytes.length == 0) {
            throw new ValidationException("The picture file is empty");
        }
        if (bytes.length > maxCustomPictureBytes) {
            throw new ValidationException("The picture has %d bytes, more than the limit of %d"
                    .formatted(bytes.length, maxCustomPictureBytes));
        }
        String note = trimToNull(sourceNote);
        if (note == null) {
            throw new ValidationException("sourceNote is required: who made or posted the picture, and where");
        }
        requireLength("sourceNote", note, MAX_SOURCE_LENGTH);
        String url = trimToNull(sourceUrl);
        requireLength("sourceUrl", url, MAX_SOURCE_LENGTH);
        String name = trimToNull(fileName);
        requireLength("The file name", name, MAX_FILE_NAME_LENGTH);
        PictureFormat format = pictureFormat(bytes);

        String sha256 = sha256(bytes);
        Optional<LegoWoodenToyCatalogItemImage> held = legoWoodenToyCatalogDao.findImage(externalCatalogItemId, sha256);
        if (held.isPresent()) {
            throw new CatalogEntryRuleException("Wooden toys catalog entry %d already holds this picture as picture %d (%s)"
                    .formatted(externalCatalogItemId, held.get().getLegoWoodenToyCatalogItemImageId(),
                            held.get().getImageSource()));
        }
        int sortOrder = legoWoodenToyCatalogDao.findImages(externalCatalogItemId).stream()
                .mapToInt(image -> image.getSortOrder() == null ? 0 : image.getSortOrder())
                .max()
                .orElse(-1) + 1;
        LegoWoodenToyCatalogItemImage stored = legoWoodenToyCatalogDao.insertImage(LegoWoodenToyCatalogItemImage.builder()
                .externalCatalogItemId(externalCatalogItemId)
                .sortOrder(sortOrder)
                .imageSource(LegoWoodenToyCatalogItemImage.SOURCE_CUSTOM)
                .image(bytes)
                .contentType(format.contentType())
                .fileName(name)
                .width(format.width())
                .height(format.height())
                .byteSize((long) bytes.length)
                .sha256(sha256)
                .sourceUrl(url)
                .sourceNote(note)
                .build());
        // The answer describes the picture; it does not send the bytes back.
        return legoWoodenToyCatalogDao.findImage(externalCatalogItemId, sha256).orElseGet(() -> {
            stored.setImage(null);
            return stored;
        });
    }

    @Override
    @Transactional
    public void removeCustomImage(Integer externalCatalogItemId, Long imageId) {
        LegoWoodenToyCatalogItemImage image = legoWoodenToyCatalogDao.findImages(externalCatalogItemId).stream()
                .filter(candidate -> imageId.equals(candidate.getLegoWoodenToyCatalogItemImageId()))
                .findFirst()
                .orElseThrow(() -> imageNotFound(externalCatalogItemId, imageId));
        if (!LegoWoodenToyCatalogItemImage.SOURCE_CUSTOM.equals(image.getImageSource())
                || !legoWoodenToyCatalogDao.deleteImage(imageId, LegoWoodenToyCatalogItemImage.SOURCE_CUSTOM)) {
            throw new CatalogEntryRuleException(("Picture %d of wooden toys catalog entry %d is one of LEGO's pictures. "
                    + "Only a custom picture can be removed").formatted(imageId, externalCatalogItemId));
        }
    }

    private LegoWoodenToyCatalogItem detail(Integer externalCatalogItemId) {
        return legoWoodenToyCatalogDao.findItem(externalCatalogItemId).orElseThrow(() -> notFound(externalCatalogItemId));
    }

    private static NotFoundException notFound(Integer externalCatalogItemId) {
        return new NotFoundException("Wooden toys catalog entry [%s] was not found".formatted(externalCatalogItemId));
    }

    private static NotFoundException imageNotFound(Integer externalCatalogItemId, Long imageId) {
        return new NotFoundException("Picture [%s] of wooden toys catalog entry [%s] was not found"
                .formatted(imageId, externalCatalogItemId));
    }

    /** The key must not name another entry of the LEGO service, whatever its item type. */
    private void requireKeyFree(String externalItemKey, Integer ownId) {
        for (ExternalCatalogItem other
                : externalCatalogItemDao.findAllByExternalServiceIdAndExternalItemKey(LEGO_SERVICE, externalItemKey)) {
            if (!other.getExternalCatalogItemId().equals(ownId)) {
                throw new CatalogEntryRuleException("externalItemKey %s is already used by catalog entry %d (%s)"
                        .formatted(externalItemKey, other.getExternalCatalogItemId(), other.getItemName()));
            }
        }
    }

    private static ExternalCatalogItem catalogItem(WoodenToyEntryRequest request) {
        String englishTitle = trimToNull(request.getEnglishTitle());
        return ExternalCatalogItem.builder()
                .externalServiceId(LEGO_SERVICE)
                .externalItemKey(request.getExternalItemKey())
                .itemName(englishTitle == null ? trimToNull(request.getOriginalTitle()) : englishTitle)
                .itemTypeCode(LegoWoodenToyCatalogItem.ITEM_TYPE_CODE)
                .yearReleased(firstYear(request.getLaunchYearText()))
                .build();
    }

    private static LegoWoodenToyCatalogItem detail(Integer externalCatalogItemId, WoodenToyEntryRequest request) {
        String productNumber = request.getProductNumber().trim();
        return LegoWoodenToyCatalogItem.builder()
                .externalCatalogItemId(externalCatalogItemId)
                .entrySource(LegoWoodenToyCatalogItem.SOURCE_CUSTOM)
                .productNumber(productNumber)
                .productNumberSortable(sortable(productNumber))
                .alternateNumberText(trimToNull(request.getAlternateNumberText()))
                .originalTitle(trimToNull(request.getOriginalTitle()))
                .englishTitle(trimToNull(request.getEnglishTitle()))
                .launchYearText(trimToNull(request.getLaunchYearText()))
                .exitYearText(trimToNull(request.getExitYearText()))
                .averageSizeText(trimToNull(request.getAverageSizeText()))
                .seriesText(trimToNull(request.getSeriesText()))
                .notesOriginal(trimToNull(request.getNotesOriginal()))
                .notesEnglish(trimToNull(request.getNotesEnglish()))
                .build();
    }

    /**
     * The form LEGO's entries sort by: the leading number padded to four digits, the rest as written
     * ({@code 1} becomes {@code 0001}, {@code 104/a} becomes {@code 0104/a}).
     */
    static String sortable(String productNumber) {
        Matcher matcher = LEADING_DIGITS.matcher(productNumber);
        if (!matcher.matches()) {
            return productNumber;
        }
        String padded = "0".repeat(4 - matcher.group(1).length()) + matcher.group(1) + matcher.group(2);
        return padded.length() > 30 ? productNumber : padded;
    }

    private static Integer firstYear(String launchYearText) {
        if (launchYearText == null) {
            return null;
        }
        Matcher matcher = YEAR.matcher(launchYearText);
        return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
    }

    private record PictureFormat(String contentType, Integer width, Integer height) {
    }

    /** The picture's media type and size in pixels, read from its bytes. Bytes that are not a picture are refused. */
    private static PictureFormat pictureFormat(byte[] bytes) {
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = stream == null ? null : ImageIO.getImageReaders(stream);
            if (readers != null && readers.hasNext()) {
                ImageReader reader = readers.next();
                try {
                    reader.setInput(stream, true, true);
                    String contentType = CONTENT_TYPES.get(reader.getFormatName().toLowerCase(Locale.ROOT));
                    if (contentType != null) {
                        return new PictureFormat(contentType, reader.getWidth(0), reader.getHeight(0));
                    }
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | RuntimeException e) {
            // Not readable as one of the formats above: fall through to the remaining checks.
        }
        if (isWebp(bytes)) {
            return new PictureFormat("image/webp", null, null);
        }
        throw new ValidationException("The file is not a picture this service accepts (JPEG, PNG, GIF, BMP or WebP)");
    }

    private static boolean isWebp(byte[] bytes) {
        return bytes.length > 12
                && "RIFF".equals(new String(bytes, 0, 4, StandardCharsets.US_ASCII))
                && "WEBP".equals(new String(bytes, 8, 4, StandardCharsets.US_ASCII));
    }

    private static void requireLength(String field, String value, int max) {
        if (value != null && value.length() > max) {
            throw new ValidationException("%s has %d characters, more than %d".formatted(field, value.length(), max));
        }
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static WoodenToyEntryResponse toResponse(ExternalCatalogItem catalogItem, LegoWoodenToyCatalogItem detail,
                                                     List<LegoWoodenToyCatalogItemImage> images) {
        return WoodenToyEntryResponse.builder()
                .externalCatalogItemId(catalogItem.getExternalCatalogItemId())
                .externalItemKey(catalogItem.getExternalItemKey())
                .entrySource(detail.getEntrySource())
                .itemName(catalogItem.getItemName())
                .itemUrl(catalogItem.getItemUrl())
                .yearReleased(catalogItem.getYearReleased())
                .productNumber(detail.getProductNumber())
                .alternateNumberText(detail.getAlternateNumberText())
                .originalTitle(detail.getOriginalTitle())
                .englishTitle(detail.getEnglishTitle())
                .launchYearText(detail.getLaunchYearText())
                .exitYearText(detail.getExitYearText())
                .averageSizeText(detail.getAverageSizeText())
                .seriesText(detail.getSeriesText())
                .notesOriginal(detail.getNotesOriginal())
                .notesEnglish(detail.getNotesEnglish())
                .createdAt(detail.getCreatedAt())
                .updatedAt(detail.getUpdatedAt())
                .images(images)
                .build();
    }
}
