package com.marketplace.product.service;

import com.marketplace.category.service.CategoryService;
import com.marketplace.product.api.CreateProductRequest;
import com.marketplace.product.api.CreateSkuRequest;
import com.marketplace.product.api.UpdateProductBasicInfoRequest;
import com.marketplace.product.api.UpdateSkuRequest;
import com.marketplace.product.api.StockAdjustment;
import com.marketplace.product.media.ProductImageStorage;
import com.marketplace.product.persistence.Product;
import com.marketplace.product.api.ProductDetail;
import com.marketplace.product.api.ProductListPage;
import com.marketplace.product.persistence.ProductMapper;
import com.marketplace.product.persistence.ProductSku;
import com.marketplace.product.persistence.ProductSkuMapper;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.marketplace.common.persistence.JsonbTypeHandler;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ProductService {
    private final CategoryService categories;
    private final ProductMapper products;
    private final ProductSkuMapper skus;
    private final ProductImageStorage images;

    private final ProductResponseMapper responses;

    /** Reads an administrative page, using one extra row to detect a following page. */
    @Transactional(readOnly = true)
    public ProductListPage list(Long categoryId, String keyword, String status, String skuCode, int page) {
        int pageSize = 20;
        long offset = (page - 1L) * pageSize;
        return buildPage(products.findSummaries(categoryId, keyword.strip(), status,
                skuCode.strip().toUpperCase(Locale.ROOT), pageSize + 1, offset), pageSize);
    }

    /** Adds all SKU rows for a page using one batched query. */
    private ProductListPage buildPage(List<Product> found, int pageSize) {
        boolean hasNext = found.size() > pageSize;
        List<Product> pageProducts = hasNext ? found.subList(0, pageSize) : found;
        if (pageProducts.isEmpty()) return new ProductListPage(List.of(), false);

        // Fetch SKUs for the displayed products together and keep the original product page order.
        List<Long> ids = pageProducts.stream().map(Product::getId).toList();
        Map<Long, List<ProductDetail.SkuDetail>> skusByProduct = skus.selectList(Wrappers.<ProductSku>lambdaQuery()
                .in(ProductSku::getProductId, ids)
                .orderByAsc(ProductSku::getId))
                .stream().map(responses::sku)
                .collect(Collectors.groupingBy(ProductDetail.SkuDetail::productId));

        List<ProductListPage.Item> items = pageProducts.stream()
                // Attach only the SKUs owned by this product.
                .map(product -> responses.item(product, imageUrl(product), skusByProduct.getOrDefault(product.getId(), List.of())))
                .toList();
        return new ProductListPage(items, hasNext);
    }

    /** Saves a draft and its optional first SKU in the same transaction. */
    @Transactional
    public ProductDetail create(CreateProductRequest request) {
        requireSubcategory(request.categoryId());
        var attributes = request.attributes() == null ? JsonNodeFactory.instance.objectNode() : request.attributes();
        ProductValues.validate(attributes, "attributes");
        Product product = new Product(request.categoryId(), request.name().strip(), cleanDescription(request.description()), attributes);
        products.insert(product);
        if (request.initialSku() != null) {
            createInitialSku(product.getId(), request.initialSku());
        }
        return get(product.getId());
    }

    /** Generates the first SKU's code and stores its validated prices, specifications, and optional stock. */
    private void createInitialSku(long productId, CreateProductRequest.InitialSku input) {
        validateSalePrice(input.price(), input.salePrice());
        var specifications = input.specifications() == null ? JsonNodeFactory.instance.objectNode() : input.specifications();
        ProductValues.validate(specifications, "specifications");
        String code = "SKU-" + UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        var sku = new ProductSku(productId, code, specifications, input.price());
        sku.setSalePrice(input.salePrice());
        sku.setAvailableStock(input.availableStock());
        insertSku(sku);
    }

    /** Edits product details without changing publication or replacing SKU records. */
    @Transactional
    public ProductDetail updateBasicInfo(long id, UpdateProductBasicInfoRequest request) {
        Product product = lockEditableProduct(id);
        requireSubcategory(request.categoryId());
        String description = cleanDescription(request.description());
        if ("PUBLISHED".equals(product.getStatus())) {
            validatePublication(product, request.categoryId(), description);
        }

        var update = Wrappers.<Product>lambdaUpdate()
                .eq(Product::getId, id)
                .set(Product::getCategoryId, request.categoryId())
                .set(Product::getName, request.name().strip())
                .set(Product::getDescription, description);
        if (request.attributes() != null && !request.attributes().isNull()) {
            ProductValues.validate(request.attributes(), "attributes");
            update.set(Product::getAttributes, request.attributes(),
                    "typeHandler=" + JsonbTypeHandler.class.getName());
        }
        products.update(null, update);
        return get(id);
    }

    /** Checks that the selected category exists and belongs to a department. */
    private void requireSubcategory(long categoryId) {
        if (categories.get(categoryId).getParentId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a subcategory for the product.");
        }
    }

    /** Stores absent or blank descriptions as null and preserves breaks within written text. */
    private static String cleanDescription(String description) {
        return description == null || description.isBlank() ? null : description.strip();
    }

    /** Appends a SKU to an existing product and returns the updated product and SKU list. */
    @Transactional
    public ProductDetail addSku(long productId, CreateSkuRequest input) {
        Product product = lockEditableProduct(productId);
        ProductValues.validate(input.specifications(), "specifications");
        ProductSku sku = new ProductSku(productId, input.code().toUpperCase(Locale.ROOT),
                input.specifications(), input.price());
        insertSku(sku);
        return detail(product);
    }

    /** Inserts a SKU and reports a stock code or specification collision as a conflict. */
    private void insertSku(ProductSku sku) {
        try {
            skus.insert(sku);
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "SKU code or specification combination already exists.", exception);
        }
    }

    /** Rejects an optional sale price that is at least as high as its regular price. */
    private static void validateSalePrice(BigDecimal price, BigDecimal salePrice) {
        if (salePrice != null && salePrice.compareTo(price) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sale price must be lower than regular price.");
        }
    }

    /** Reprices a SKU without rewriting its live inventory. */
    @Transactional
    public ProductDetail updateSku(long productId, long skuId, UpdateSkuRequest request) {
        Product product = lockEditableProduct(productId);
        validateSalePrice(request.price(), request.salePrice());
        int updated = skus.update(null, Wrappers.<ProductSku>lambdaUpdate()
                .eq(ProductSku::getId, skuId)
                .eq(ProductSku::getProductId, productId)
                .set(ProductSku::getPrice, request.price())
                .set(ProductSku::getSalePrice, request.salePrice()));
        if (updated == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "SKU not found for this product.");
        return detail(product);
    }

    /** Updates the counted stock only if its baseline still matches the live SKU. */
    @Transactional
    public ProductDetail adjustStock(long productId, long skuId, StockAdjustment request) {
        Product product = lockEditableProduct(productId);
        int updated = skus.update(null, Wrappers.<ProductSku>lambdaUpdate()
                .eq(ProductSku::getId, skuId)
                .eq(ProductSku::getProductId, productId)
                .eq(ProductSku::getAvailableStock, request.expectedAvailableStock())
                .set(ProductSku::getAvailableStock, request.availableStock()));
        if (updated == 0) {
            ProductSku current = skus.selectById(skuId);
            if (current == null || current.getProductId() != productId) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "SKU not found for this product.");
            }
            var conflict = new ResponseStatusException(HttpStatus.CONFLICT, "Available stock changed. Review the current count.");
            conflict.getBody().setProperty("code", "INVENTORY_CHANGED");
            conflict.getBody().setProperty("availableStock", current.getAvailableStock());
            throw conflict;
        }
        return detail(product);
    }

    /** Removes one SKU while its parent is unpublished and returns the remaining variants. */
    @Transactional
    public ProductDetail deleteDraftSku(long id, long skuId) {
        Product product = lockEditableProduct(id);
        if (!"DRAFT".equals(product.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unpublish the product before removing a SKU.");
        }
        int removed = skus.delete(Wrappers.<ProductSku>lambdaQuery()
                .eq(ProductSku::getProductId, id).eq(ProductSku::getId, skuId));
        if (removed == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "SKU not found for this product.");
        return detail(product);
    }

    /** Removes an unpublished product and its variants, then cleans up the image after commit. */
    @Transactional
    public void deleteDraft(long id) {
        Product product = lockEditableProduct(id);
        if (!"DRAFT".equals(product.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unpublish the product before deleting it.");
        }
        skus.delete(Wrappers.<ProductSku>lambdaQuery().eq(ProductSku::getProductId, id));
        products.deleteById(id);
        if (product.getImageKey() != null) {
            UUID key = UUID.fromString(product.getImageKey());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                /** Removes the image only after its database row is committed as deleted. */
                @Override
                public void afterCommit() {
                    images.discard(key);
                }
            });
        }
    }

    /** Replaces the main image and removes the superseded file after a successful commit. */
    @Transactional
    public ProductDetail replaceImage(long id, MultipartFile file) {
        Product product = lockEditableProduct(id);
        UUID previous = product.getImageKey() == null ? null : UUID.fromString(product.getImageKey());
        UUID key = images.save(file);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** Removes the old image on commit or the replacement if the write fails. */
            @Override
            public void afterCompletion(int status) {
                images.discard(status == STATUS_COMMITTED ? previous : key);
            }
        });
        products.update(null, Wrappers.<Product>lambdaUpdate()
                .eq(Product::getId, id)
                .set(Product::getImageKey, key.toString()));
        product.setImageKey(key.toString());
        return detail(product);
    }

    /** Reads the main image for an existing product. */
    @Transactional(readOnly = true)
    public Resource readImage(long id) {
        return readImageFor(requireProduct(id));
    }

    /** Publishes a complete product or returns it to draft. */
    @Transactional
    public ProductDetail setPublished(long id, boolean published) {
        Product product = lockEditableProduct(id);
        if (published) {
            validatePublication(product, product.getCategoryId(), product.getDescription());
        }

        return changeStatus(product, published ? "PUBLISHED" : "DRAFT");
    }

    /** Moves an unpublished product to the archive or restores it to draft. */
    @Transactional
    public ProductDetail setArchived(long id, boolean archived) {
        Product product = lockProduct(id);
        if ("PUBLISHED".equals(product.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unpublish the product before archiving it.");
        }
        return changeStatus(product, archived ? "ARCHIVED" : "DRAFT");
    }

    /** Updates only the locked product's state and returns its current catalog data. */
    private ProductDetail changeStatus(Product product, String status) {
        if (!status.equals(product.getStatus())) {
            products.update(null, Wrappers.<Product>lambdaUpdate()
                    .eq(Product::getId, product.getId())
                    .set(Product::getStatus, status));
            product.setStatus(status);
        }
        return detail(product);
    }

    /** Keeps published products complete when publishing or changing their public details. */
    private void validatePublication(Product product, long categoryId, String description) {
        requireEnabledCategory(categoryId);
        if (description == null || description.isBlank() || product.getImageKey() == null
                || !skus.exists(Wrappers.<ProductSku>lambdaQuery().eq(ProductSku::getProductId, product.getId()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Add a description, main image, and at least one SKU before publishing.");
        }
        readImageFor(product);
    }

    /** Returns a published product only when both levels of its category are enabled. */
    @Transactional(readOnly = true)
    public ProductDetail getPublished(long id) {
        return detail(requirePublished(id));
    }

    /** Serves an image only for a product visible to shoppers. */
    @Transactional(readOnly = true)
    public Resource readPublishedImage(long id) {
        return readImageFor(requirePublished(id));
    }

    /** Lists a page of customer-visible items without including draft catalog data. */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public ProductListPage listPublished(long categoryId, int page) {
        int pageSize = 20;
        return buildPage(products.findPublishedSummaries(categoryId, false, null, pageSize + 1, (page - 1L) * pageSize),
                pageSize);
    }

    /** Returns up to eight visible products with an in-stock discounted variant. */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<ProductListPage.Item> listOffers() {
        int featuredLimit = 8;
        return buildPage(products.findPublishedSummaries(null, true, null, featuredLimit, 0), featuredLimit).items();
    }

    /** Batch-loads public product cards and indexes them by product ID for ranking lookups. */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<Long, ProductListPage.Item> findPublishedCardsById(List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return buildPage(products.findPublishedSummaries(null, false, ids, ids.size(), 0), ids.size()).items()
                .stream().collect(Collectors.toMap(ProductListPage.Item::id, Function.identity()));
    }

    /** Checks the published status and category visibility without revealing unavailable products. */
    private Product requirePublished(long id) {
        Product product = requireProduct(id);
        if (!"PUBLISHED".equals(product.getStatus())) throw productNotFound();
        try {
            requireEnabledCategory(product.getCategoryId());
        } catch (ResponseStatusException | com.marketplace.category.service.CategoryNotFoundException exception) {
            throw productNotFound();
        }
        return product;
    }

    /** Ensures the product belongs to an enabled subcategory under an enabled department. */
    private void requireEnabledCategory(long id) {
        var category = categories.get(id);
        if (!category.getEnabled() || category.getParentId() == null || !categories.get(category.getParentId()).getEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Enable the product's department and subcategory before publishing.");
        }
    }

    /** Locks a product and rejects any catalog mutation while it is archived. */
    private Product lockEditableProduct(long id) {
        Product product = lockProduct(id);
        if ("ARCHIVED".equals(product.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Restore the archived product before making changes.");
        }
        return product;
    }

    /** Acquires a row lock before reading data used by a publication or image change. */
    private Product lockProduct(long id) {
        if (products.lockById(id) == null) throw productNotFound();
        return requireProduct(id);
    }

    /** Resolves a stored image key into the JPEG resource. */
    private Resource readImageFor(Product product) {
        return images.read(product.getImageKey() == null ? null : UUID.fromString(product.getImageKey()));
    }

    /** Builds a versioned relative image path so a replaced image refreshes in the browser. */
    private static String imageUrl(Product product) {
        return product.getImageKey() == null ? null : "/products/" + product.getId() + "/image?v=" + product.getImageKey();
    }

    /** Uses one safe response for missing or non-public products. */
    private static ResponseStatusException productNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found.");
    }

    /** Returns a product with its SKUs in ID order, or reports a missing product. */
    @Transactional(readOnly = true)
    public ProductDetail get(long id) {
        return detail(requireProduct(id));
    }

    /** Resolves the product targeted by a read or SKU creation request. */
    private Product requireProduct(long id) {
        Product product = products.selectById(id);
        if (product == null) {
            throw productNotFound();
        }
        return product;
    }

    /** Reads the variants and combines them with the supplied product. */
    private ProductDetail detail(Product product) {
        List<ProductSku> variants = skus.selectList(Wrappers.<ProductSku>lambdaQuery()
                .eq(ProductSku::getProductId, product.getId())
                .orderByAsc(ProductSku::getId));
        return responses.detail(product, imageUrl(product), variants.stream().map(responses::sku).toList());
    }
}
