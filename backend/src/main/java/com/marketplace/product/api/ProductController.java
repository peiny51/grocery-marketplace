package com.marketplace.product.api;

import com.marketplace.product.service.ProductService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/products")
public class ProductController {
    private final ProductService service;

    /** Lists active products by default and archived products when explicitly requested. */
    @GetMapping
    public ProductListPage list(@RequestParam(required = false) @Positive Long categoryId,
                                @RequestParam(defaultValue = "") @Size(max = 150) String name,
                                @RequestParam(defaultValue = "") @Pattern(regexp = "DRAFT|PUBLISHED|ARCHIVED|SOLD_OUT|") String status,
                                @RequestParam(defaultValue = "") @Size(max = 60) String skuCode,
                                @RequestParam(defaultValue = "1") @Positive int page) {
        return service.list(categoryId, name, status, skuCode, page);
    }

    /** Saves a draft and returns its resource location and persisted details. */
    @PostMapping
    public ResponseEntity<ProductDetail> create(@Valid @RequestBody CreateProductRequest request) {
        ProductDetail detail = service.create(request);
        return ResponseEntity.created(URI.create("/api/admin/products/" + detail.id())).body(detail);
    }

    /** Updates product basics and returns the stored detail for the same product. */
    @PutMapping("/{id}/basic-info")
    public ProductDetail updateBasicInfo(@PathVariable long id, @Valid @RequestBody UpdateProductBasicInfoRequest request) {
        return service.updateBasicInfo(id, request);
    }

    /** Creates one SKU under the specified product and returns the updated detail. */
    @PostMapping("/{id}/skus")
    @ResponseStatus(HttpStatus.CREATED)
    public ProductDetail addSku(@PathVariable long id, @Valid @RequestBody CreateSkuRequest request) {
        return service.addSku(id, request);
    }

    /** Changes one SKU's prices, validating its owning product. */
    @PutMapping("/{id}/skus/{skuId}")
    public ProductDetail updateSku(@PathVariable long id, @PathVariable long skuId,
                                   @Valid @RequestBody UpdateSkuRequest request) {
        return service.updateSku(id, skuId, request);
    }

    /** Applies a stock count only if the checkout path has not changed its baseline. */
    @PutMapping("/{id}/skus/{skuId}/inventory")
    public ProductDetail adjustStock(@PathVariable long id, @PathVariable long skuId,
                                     @Valid @RequestBody StockAdjustment request) {
        return service.adjustStock(id, skuId, request);
    }

    /** Removes a single variant from a draft. */
    @DeleteMapping("/{id}/skus/{skuId}")
    public ProductDetail deleteDraftSku(@PathVariable long id, @PathVariable long skuId) {
        return service.deleteDraftSku(id, skuId);
    }

    /** Removes a draft and its variants after the administrator confirms deletion. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDraft(@PathVariable long id) {
        service.deleteDraft(id);
    }

    /** Uploads and associates a new main image. */
    @PutMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProductDetail replaceImage(@PathVariable long id, @RequestParam("file") MultipartFile file) {
        return service.replaceImage(id, file);
    }

    /** Reads the main image for an administrative preview. */
    @GetMapping(value = "/{id}/image", produces = MediaType.IMAGE_JPEG_VALUE)
    public Resource image(@PathVariable long id) {
        return service.readImage(id);
    }

    /** Publishes the product or returns it to draft. */
    @PutMapping("/{id}/publication")
    public ProductDetail publish(@PathVariable long id, @Valid @RequestBody PublicationRequest request) {
        return service.setPublished(id, request.published());
    }

    /** Specifies the target publication state. */
    public record PublicationRequest(@NotNull Boolean published) {
    }

    /** Archives an unpublished product or restores an archived product to draft. */
    @PutMapping("/{id}/archive")
    public ProductDetail archive(@PathVariable long id, @Valid @RequestBody ArchiveRequest request) {
        return service.setArchived(id, request.archived());
    }

    /** Specifies the desired archive state so a repeated request is safe. */
    public record ArchiveRequest(@NotNull Boolean archived) {
    }

    /** Returns product details including the persisted SKU list. */
    @GetMapping("/{id}")
    public ProductDetail get(@PathVariable long id) {
        return service.get(id);
    }
}
