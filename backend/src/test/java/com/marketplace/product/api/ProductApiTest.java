package com.marketplace.product.api;

import com.marketplace.support.TestDatabaseGuard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import javax.imageio.ImageIO;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class ProductApiTest {
    private static final String API = "/api/admin/products";
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    private Long categoryId;
    private Long rootId;

    /** Creates a category fixture after checking the actual database and role. */
    @BeforeEach
    void createCategory() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("marketplace_test");
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("marketplace_test");
        rootId = jdbc.queryForObject("INSERT INTO categories (name) VALUES ('Product test root') RETURNING id", Long.class);
        categoryId = jdbc.queryForObject("""
                INSERT INTO categories (name, parent_id)
                VALUES ('Product test footwear', ?) RETURNING id
                """, Long.class, rootId);
    }

    /** Removes only rows belonging to this test's category, in dependency order. */
    @AfterEach
    void cleanFixtures() {
        if (categoryId == null) return;
        jdbc.update("DELETE FROM product_skus WHERE product_id IN (SELECT id FROM products WHERE category_id = ?)", categoryId);
        jdbc.update("DELETE FROM products WHERE category_id = ?", categoryId);
        jdbc.update("DELETE FROM categories WHERE id = ?", categoryId);
        jdbc.update("DELETE FROM categories WHERE id = ?", rootId);
    }

    /** Verifies discount validation, single-row edits and cross-product ownership. */
    @Test
    void editsOnlySelectedSku() throws Exception {
        var product = createDraftWithSkus(null, "PRICE-42", "PRICE-43");
        var other = createDraftWithSkus(null, "OTHER-42", "OTHER-43");
        long id = product.get("id").asLong();
        long skuId = product.get("skus").get(0).get("id").asLong();
        String url = API + "/" + id + "/skus/" + skuId;
        String updates = """
                {"price":12.50,"salePrice":9.25}
                """;
        mvc.perform(put(API + "/" + other.get("id").asLong() + "/skus/" + skuId)
                .contentType(MediaType.APPLICATION_JSON).content(updates)).andExpect(status().isNotFound());
        mvc.perform(put(url).contentType(MediaType.APPLICATION_JSON)
                .content(updates.replace("9.25", "12.50"))).andExpect(status().isBadRequest());
        mvc.perform(put(url + "/inventory").contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedAvailableStock\":0,\"availableStock\":-1}")).andExpect(status().isBadRequest());
        mvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(updates))
                .andExpect(status().isOk()).andExpect(jsonPath("$.skus[0].salePrice").value(9.25));
        mvc.perform(put(url + "/inventory").contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedAvailableStock\":0,\"availableStock\":18}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skus[0].availableStock").value(18))
                .andExpect(jsonPath("$.skus[1].availableStock").value(0));
        mvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(updates.replace("9.25", "null")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.skus[0].salePrice").isEmpty());
        mvc.perform(delete(API + "/" + other.get("id").asLong() + "/skus/" + skuId))
                .andExpect(status().isNotFound());
        mvc.perform(delete(url)).andExpect(status().isOk())
                .andExpect(jsonPath("$.skus.length()").value(1))
                .andExpect(jsonPath("$.skus[0].code").value("PRICE-43"));
    }

    /** Exercises image validation and resizing, category visibility, publication and draft deletion. */
    @Test
    void publishesCompleteProductAndHidesItWhenUnavailable() throws Exception {
        var created = createDraftWithSkus("Keep frozen.", "LIVE-42", "LIVE-43");
        long id = created.get("id").asLong();
        String admin = API + "/" + id;
        String shop = "/api/products/" + id;
        String publish = """
                {"published":true}
                """;
        mvc.perform(get(shop)).andExpect(status().isNotFound());
        mvc.perform(put(admin + "/publication").contentType(MediaType.APPLICATION_JSON).content(publish))
                .andExpect(status().isConflict());

        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1600, 800, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var valid = new MockMultipartFile("file", "product.png", "image/png", bytes.toByteArray());
        mvc.perform(multipart(HttpMethod.PUT, admin + "/image").file(valid))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").isString());
        var invalid = new MockMultipartFile("file", "invalid.png", "image/png", new byte[]{0, 1});
        mvc.perform(multipart(HttpMethod.PUT, admin + "/image").file(invalid)).andExpect(status().isBadRequest());
        var stored = mvc.perform(get(admin + "/image")).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG)).andReturn();
        var image = ImageIO.read(new ByteArrayInputStream(stored.getResponse().getContentAsByteArray()));
        assertThat(image.getWidth()).isEqualTo(1200);
        assertThat(image.getHeight()).isEqualTo(600);
        mvc.perform(get(shop + "/image")).andExpect(status().isNotFound());

        mvc.perform(put(admin + "/publication").contentType(MediaType.APPLICATION_JSON).content(publish))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        String liveEdit = json.writeValueAsString(Map.of("name", "Updated product", "categoryId", categoryId,
                "description", "Revised description.", "attributes", Map.of("organic", true, "weight", 2.5)));
        mvc.perform(put(admin + "/basic-info").contentType(MediaType.APPLICATION_JSON).content(liveEdit))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.skus[0].id").value(created.get("skus").get(0).get("id").asLong()));
        mvc.perform(put(admin + "/basic-info").contentType(MediaType.APPLICATION_JSON)
                .content(liveEdit.replace("Revised description.", ""))).andExpect(status().isConflict());
        mvc.perform(get(shop)).andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Revised description."))
                .andExpect(jsonPath("$.attributes.organic").value(true))
                .andExpect(jsonPath("$.attributes.weight").value(2.5));
        mvc.perform(get(shop + "/image")).andExpect(status().isOk());
        mvc.perform(get(API).param("status", "PUBLISHED").param("skuCode", "live-42"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].skus.length()").value(2));
        mvc.perform(get(API).param("status", "DRAFT").param("skuCode", "LIVE-42"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(API).param("skuCode", "LIVE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(API).param("status", "INVALID")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/products").param("categoryId", rootId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].skus.length()").value(2));
        long skuId = created.get("skus").get(0).get("id").asLong();
        String skuUrl = admin + "/skus/" + skuId;
        mvc.perform(delete(skuUrl)).andExpect(status().isConflict());
        mvc.perform(get("/api/products/offers")).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        String discount = """
                {"price":12.50,"salePrice":9.25}
                """;
        mvc.perform(put(skuUrl).contentType(MediaType.APPLICATION_JSON).content(discount)).andExpect(status().isOk());
        mvc.perform(get("/api/products/offers")).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(put(skuUrl + "/inventory").contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedAvailableStock\":0,\"availableStock\":10}")).andExpect(status().isOk());
        mvc.perform(get("/api/products/offers")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].skus[0].salePrice").value(9.25));

        mvc.perform(delete(admin)).andExpect(status().isConflict());
        jdbc.update("UPDATE categories SET enabled = false WHERE id = ?", rootId);
        mvc.perform(get(shop)).andExpect(status().isNotFound());
        mvc.perform(get("/api/products/offers")).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(get("/api/products").param("categoryId", categoryId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(put(admin + "/publication").contentType(MediaType.APPLICATION_JSON)
                .content(publish.replace("true", "false"))).andExpect(status().isOk());
        mvc.perform(delete(admin)).andExpect(status().isNoContent());
        mvc.perform(get(admin)).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM product_skus WHERE product_id = ?", Integer.class, id)).isZero();
    }

    /** Verifies archive visibility, read-only behavior, and restoration without losing catalog data. */
    @Test
    void archivesAndRestoresCatalogData() throws Exception {
        var draft = createDraftWithSkus("Seasonal sample.", "ARCHIVE-42", "ARCHIVE-43");
        long id = draft.get("id").asLong();
        String admin = API + "/" + id;
        String shop = "/api/products/" + id;
        String archive = "{\"archived\":true}";
        String restore = "{\"archived\":false}";
        String publish = "{\"published\":true}";
        String unpublish = "{\"published\":false}";
        String sku = admin + "/skus/" + draft.get("skus").get(0).get("id").asLong();
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var image = new MockMultipartFile("file", "archive.png", "image/png", bytes.toByteArray());
        mvc.perform(multipart(HttpMethod.PUT, admin + "/image").file(image)).andExpect(status().isOk());
        String prices = "{\"price\":10,\"salePrice\":8}";
        mvc.perform(put(sku).contentType(MediaType.APPLICATION_JSON).content(prices)).andExpect(status().isOk());
        mvc.perform(put(sku + "/inventory").contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedAvailableStock\":0,\"availableStock\":7}")).andExpect(status().isOk());
        mvc.perform(put(admin + "/publication").contentType(MediaType.APPLICATION_JSON).content(publish))
                .andExpect(status().isOk());
        mvc.perform(put(admin + "/archive").contentType(MediaType.APPLICATION_JSON).content(archive))
                .andExpect(status().isConflict());
        var before = json.readTree(mvc.perform(put(admin + "/publication").contentType(MediaType.APPLICATION_JSON)
                .content(unpublish)).andReturn().getResponse().getContentAsString());

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(put(admin + "/archive").contentType(MediaType.APPLICATION_JSON).content(archive))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ARCHIVED"));
        }
        mvc.perform(get(API).param("categoryId", categoryId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(API).param("status", "ARCHIVED").param("skuCode", "archive-42"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id));
        mvc.perform(get(admin + "/image")).andExpect(status().isOk());
        mvc.perform(get(shop)).andExpect(status().isNotFound());
        mvc.perform(get(shop + "/image")).andExpect(status().isNotFound());
        mvc.perform(get("/api/products").param("categoryId", categoryId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get("/api/products/offers"))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(put(sku).contentType(MediaType.APPLICATION_JSON).content(prices)).andExpect(status().isConflict());
        mvc.perform(multipart(HttpMethod.PUT, admin + "/image").file(image)).andExpect(status().isConflict());
        mvc.perform(put(admin + "/publication").contentType(MediaType.APPLICATION_JSON).content(publish))
                .andExpect(status().isConflict());
        mvc.perform(put(admin + "/basic-info").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("categoryId", categoryId, "name", "Edited"))))
                .andExpect(status().isConflict());
        mvc.perform(delete(admin)).andExpect(status().isConflict());

        var restored = json.readTree(mvc.perform(put(admin + "/archive").contentType(MediaType.APPLICATION_JSON)
                .content(restore)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(restored).isEqualTo(before);
        mvc.perform(get(shop)).andExpect(status().isNotFound());
        mvc.perform(put(admin + "/publication").contentType(MediaType.APPLICATION_JSON).content(publish))
                .andExpect(status().isOk());
        mvc.perform(get(shop)).andExpect(status().isOk());
        mvc.perform(put(admin + "/publication").contentType(MediaType.APPLICATION_JSON).content(unpublish));
        mvc.perform(delete(admin));
    }

    /** Saves the first SKU with the product and retains that SKU when another pack is added. */
    @Test
    void createsInitialSkuAndKeepsItWhenAddingAnotherPack() throws Exception {
        String request = json.writeValueAsString(Map.of(
                "categoryId", categoryId, "name", "Chicken Drumsticks",
                "attributes", Map.of("storage", "Chilled"),
                "initialSku", Map.of("price", 6.99, "salePrice", 5.99, "availableStock", 20,
                        "specifications", Map.of("packSize", "500 g"))));
        var draft = json.readTree(mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.attributes.storage").value("Chilled"))
                .andExpect(jsonPath("$.skus.length()").value(1))
                .andExpect(jsonPath("$.skus[0].specifications.packSize").value("500 g"))
                .andExpect(jsonPath("$.skus[0].price").value(6.99))
                .andExpect(jsonPath("$.skus[0].salePrice").value(5.99))
                .andExpect(jsonPath("$.skus[0].availableStock").value(20))
                .andReturn().getResponse().getContentAsString());
        var firstSku = draft.get("skus").get(0);
        assertThat(firstSku.get("code").asText()).startsWith("SKU-");

        String newPack = json.writeValueAsString(Map.of(
                "code", "CHICKEN-1KG", "price", 11.99, "specifications", Map.of("packSize", "1 kg")));
        mvc.perform(post(API + "/" + draft.get("id").asLong() + "/skus")
                        .contentType(MediaType.APPLICATION_JSON).content(newPack))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.skus.length()").value(2))
                .andExpect(jsonPath("$.skus[0].id").value(firstSku.get("id").asLong()))
                .andExpect(jsonPath("$.skus[0].availableStock").value(20))
                .andExpect(jsonPath("$.skus[1].code").value("CHICKEN-1KG"));
    }

    /** Preserves optional draft pricing and rolls back a draft if its first SKU is invalid. */
    @Test
    void defaultsOptionalInitialSkuValuesAndRollsBackInvalidPricing() throws Exception {
        String empty = json.writeValueAsString(Map.of("categoryId", categoryId, "name", "Unpriced draft"));
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(empty))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.skus").isEmpty());
        String priced = json.writeValueAsString(Map.of("categoryId", categoryId, "name", "Single pack",
                "initialSku", Map.of("price", 4.99)));
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(priced))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.skus[0].specifications").isEmpty())
                .andExpect(jsonPath("$.skus[0].availableStock").value(0));

        String invalid = json.writeValueAsString(Map.of("categoryId", categoryId, "name", "Invalid first SKU",
                "initialSku", Map.of("price", 5, "salePrice", 6)));
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM products WHERE category_id = ? AND name = ?",
                Integer.class, categoryId, "Invalid first SKU")).isZero();
    }

    /** Checks the persisted draft, round-tripped JSON and database stock default. */
    @Test
    void savesAndReadsDraftWithSkus() throws Exception {
        long id = createDraftWithSkus(null, "DRAFT-42", "DRAFT-43").get("id").asLong();
        mvc.perform(get(API + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attributes.waterproof").value(true))
                .andExpect(jsonPath("$.skus.length()").value(2))
                .andExpect(jsonPath("$.skus[0].specifications.size").value("42"))
                .andExpect(jsonPath("$.skus[0].availableStock").value(0))
                .andExpect(jsonPath("$.skus[1].code").value("DRAFT-43"));
    }

    /** Writes product descriptions and edits draft basics without replacing existing SKUs. */
    @Test
    void savesAndEditsDraftDescription() throws Exception {
        var draft = createDraftWithSkus("  Original description.  ", "DESC-42", "DESC-43");
        assertThat(draft.get("description").asText()).isEqualTo("Original description.");
        long id = draft.get("id").asLong();
        long skuId = draft.get("skus").get(0).get("id").asLong();
        String description = "Frozen pork and chive dumplings.\nKeep frozen.";
        String update = json.writeValueAsString(Map.of(
                "name", "Pork & Chive Dumplings", "categoryId", categoryId, "description", description));
        mvc.perform(put(API + "/" + id + "/basic-info").contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        mvc.perform(get(API + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Pork & Chive Dumplings"))
                .andExpect(jsonPath("$.description").value(description))
                .andExpect(jsonPath("$.skus[0].id").value(skuId))
                .andExpect(jsonPath("$.attributes.waterproof").value(true));

        String clearAttributes = json.writeValueAsString(Map.of(
                "name", "Pork & Chive Dumplings", "categoryId", categoryId, "description", description, "attributes", Map.of()));
        mvc.perform(put(API + "/" + id + "/basic-info").contentType(MediaType.APPLICATION_JSON).content(clearAttributes))
                .andExpect(status().isOk()).andExpect(jsonPath("$.attributes").isEmpty());
        mvc.perform(put(API + "/" + id + "/basic-info").contentType(MediaType.APPLICATION_JSON)
                .content(clearAttributes.replace("\"attributes\":{}", "\"attributes\":[]"))).andExpect(status().isBadRequest());

        String invalidCategory = json.writeValueAsString(Map.of("name", "Invalid", "categoryId", rootId));
        mvc.perform(put(API + "/" + id + "/basic-info").contentType(MediaType.APPLICATION_JSON).content(invalidCategory))
                .andExpect(status().isBadRequest());
        jdbc.update("UPDATE products SET status = 'PUBLISHED' WHERE id = ?", id);
        mvc.perform(put(API + "/" + id + "/basic-info").contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isConflict());
    }

    /** Filters draft summaries by subcategory and literal name, with a stable second page. */
    @Test
    void listsExistingProductsByCategoryAndName() throws Exception {
        long otherCategory = jdbc.queryForObject("""
                INSERT INTO categories (name, parent_id) VALUES ('Other test subcategory', ?) RETURNING id
                """, Long.class, rootId);
        try {
            jdbc.update("INSERT INTO products (category_id, name) VALUES (?, 'Frozen Duck 100%')", otherCategory);
            jdbc.update("INSERT INTO products (category_id, name) VALUES (?, 'Frozen Chicken')", categoryId);
            jdbc.update("""
                    INSERT INTO products (category_id, name)
                    SELECT ?, 'Frozen Duck 100% ' || sequence
                    FROM generate_series(1, 21) AS sequence
                    """, categoryId);

            mvc.perform(get(API).param("categoryId", categoryId.toString()).param("name", "duck 100%"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(20))
                    .andExpect(jsonPath("$.items[0].name").value("Frozen Duck 100% 21"))
                    .andExpect(jsonPath("$.items[0].categoryId").value(categoryId))
                    .andExpect(jsonPath("$.items[0].status").value("DRAFT"))
                    .andExpect(jsonPath("$.hasNext").value(true));

            mvc.perform(get(API).param("categoryId", categoryId.toString()).param("name", "duck 100%").param("page", "2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].name").value("Frozen Duck 100% 1"))
                    .andExpect(jsonPath("$.hasNext").value(false));

            mvc.perform(get(API).param("page", "0")).andExpect(status().isBadRequest());
        } finally {
            jdbc.update("DELETE FROM products WHERE category_id = ?", otherCategory);
            jdbc.update("DELETE FROM categories WHERE id = ?", otherCategory);
        }
    }

    /** Filters published products by all of their SKU quantities and reflects an immediate restock. */
    @Test
    void filtersSoldOutProductsAndReflectsRestock() throws Exception {
        jdbc.update("""
                INSERT INTO products (category_id, name, status) VALUES
                    (?, 'Dumplings fully sold out', 'PUBLISHED'),
                    (?, 'Dumplings mixed stock', 'PUBLISHED'),
                    (?, 'Dumplings without SKUs', 'PUBLISHED'),
                    (?, 'Dumplings draft', 'DRAFT'),
                    (?, 'Dumplings archived', 'ARCHIVED')
                """, categoryId, categoryId, categoryId, categoryId, categoryId);
        jdbc.update("""
                INSERT INTO product_skus (product_id, code, specifications, price, available_stock)
                SELECT product.id, fixture.code, jsonb_build_object('size', fixture.size), 5, fixture.stock
                FROM products product
                JOIN (VALUES
                    ('Dumplings fully sold out', 'SOLDOUT-400', '400 g', 0),
                    ('Dumplings fully sold out', 'SOLDOUT-800', '800 g', 0),
                    ('Dumplings mixed stock', 'MIXED-400', '400 g', 0),
                    ('Dumplings mixed stock', 'MIXED-800', '800 g', 5),
                    ('Dumplings draft', 'DRAFT-SOLDOUT', '400 g', 0),
                    ('Dumplings archived', 'ARCHIVED-SOLDOUT', '400 g', 0)
                ) AS fixture(name, code, size, stock) ON product.name = fixture.name
                WHERE product.category_id = ?
                """, categoryId);

        mvc.perform(get(API).param("status", "SOLD_OUT").param("categoryId", categoryId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Dumplings fully sold out"))
                .andExpect(jsonPath("$.items[0].status").value("PUBLISHED"));
        mvc.perform(get(API).param("status", "SOLD_OUT").param("name", "dumplings").param("skuCode", "soldout-400"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].skus.length()").value(2));
        mvc.perform(get(API).param("status", "SOLD_OUT").param("skuCode", "mixed-400"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());

        jdbc.update("UPDATE product_skus SET available_stock = 4 WHERE code = 'SOLDOUT-800'");
        mvc.perform(get(API).param("status", "SOLD_OUT").param("categoryId", categoryId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    /** Appends one SKU to the selected product and exposes it in the matching list row. */
    @Test
    void appendsSkuWithoutCreatingAnotherProduct() throws Exception {
        long id = createDraftWithSkus(null, "EXISTING-42", "EXISTING-43").get("id").asLong();
        String sku = """
                {"code":"new-44","price":130,"specifications":{"size":"44"}}
                """;
        mvc.perform(post(API + "/" + id + "/skus").contentType(MediaType.APPLICATION_JSON).content(sku))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.skus.length()").value(3))
                .andExpect(jsonPath("$.skus[2].productId").value(id))
                .andExpect(jsonPath("$.skus[2].availableStock").value(0));
        mvc.perform(post(API + "/" + id + "/skus").contentType(MediaType.APPLICATION_JSON)
                .content(sku.replace("new-44", "another-44")))
                .andExpect(status().isConflict());
        mvc.perform(post(API + "/" + id + "/skus").contentType(MediaType.APPLICATION_JSON)
                .content(sku.replace("\"44\"", "\"45\"")))
                .andExpect(status().isConflict());
        mvc.perform(post(API + "/" + Long.MAX_VALUE + "/skus").contentType(MediaType.APPLICATION_JSON).content(sku))
                .andExpect(status().isNotFound());
        mvc.perform(get(API).param("categoryId", categoryId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].skus.length()").value(3))
                .andExpect(jsonPath("$.items[0].skus[2].code").value("NEW-44"))
                .andExpect(jsonPath("$.items[0].skus[2].specifications.size").value("44"));
    }

    /** Rejects missing categories and non-scalar attribute values. */
    @Test
    void rejectsInvalidCategoryOrAttributes() throws Exception {
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content(payload(Long.MAX_VALUE, null)))
                .andExpect(status().isNotFound());
        String invalid = json.writeValueAsString(Map.of(
                "categoryId", categoryId, "name", "Hiking shoes", "attributes", Map.of("waterproof", List.of("yes"))));
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").exists());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM products WHERE category_id = ?", Long.class, categoryId))
                .isZero();
    }

    /** Requires a subcategory and preserves the ability to draft in a disabled subcategory. */
    @Test
    void requiresSubcategoryForNewDrafts() throws Exception {
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content(payload(rootId, null)))
                .andExpect(status().isBadRequest());

        jdbc.update("UPDATE categories SET enabled = false WHERE id = ?", categoryId);
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content(payload(categoryId, null)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.categoryId").value(categoryId));
    }

    /** Rejects inline SKUs so clients cannot accidentally create an incomplete draft. */
    @Test
    void rejectsInlineSkus() throws Exception {
        String inlineSkus = """
                {"categoryId": %d, "name": "Hiking shoes", "skus": []}
                """.formatted(categoryId);
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content(inlineSkus))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM products WHERE category_id = ?", Long.class, categoryId))
                .isZero();
    }

    /** Rejects duplicate JSON field names in product attributes. */
    @Test
    void rejectsDuplicateProductValues() throws Exception {
        String duplicateKeys = """
                {"categoryId": %d, "name": "Frozen dumplings", "attributes": {"brand": "A", "brand": "B"}}
                """.formatted(categoryId);
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(duplicateKeys))
                .andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM products WHERE category_id = ?", Long.class, categoryId))
                .isZero();
    }

    /** Creates an empty draft, appends each variant, and returns the resulting product. */
    private JsonNode createDraftWithSkus(String description, String firstCode, String secondCode) throws Exception {
        var draft = mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(payload(categoryId, description)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.skus").isEmpty()).andReturn();
        long id = json.readTree(draft.getResponse().getContentAsString()).get("id").asLong();
        String path = API + "/" + id + "/skus";
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("code", firstCode, "specifications", Map.of("size", "42"), "price", 120))))
                .andExpect(status().isCreated());
        var result = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("code", secondCode, "specifications", Map.of("size", "43"), "price", 125))))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    /** Builds the request body for a footwear draft before any SKU is added. */
    private String payload(long category, String description) throws Exception {
        return json.writeValueAsString(json.createObjectNode()
                .put("categoryId", category).put("name", "Hiking shoes").put("description", description)
                .set("attributes", json.createObjectNode().put("waterproof", true)));
    }
}
