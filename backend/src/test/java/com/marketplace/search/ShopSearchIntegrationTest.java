package com.marketplace.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.marketplace.search.service.CatalogIndexSync;
import com.marketplace.support.TestDatabaseGuard;
import java.io.IOException;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "RUN_SEARCH_IT", matches = "true")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class ShopSearchIntegrationTest {
    private static final String INDEX = "marketplace-it-" + UUID.randomUUID();
    private static final String SEARCH = "/api/products/search";
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mvc;
    @Autowired private CatalogIndexSync index;
    @Autowired private ElasticsearchClient elasticsearch;
    private Long department;
    private Long category;

    /** Gives this integration run its own disposable Elasticsearch index. */
    @DynamicPropertySource
    static void searchIndex(DynamicPropertyRegistry properties) {
        properties.add("marketplace.search.index", () -> INDEX);
    }

    /** Removes this run's catalog and search fixtures from the separate test stores. */
    @AfterEach
    void cleanUp() throws IOException {
        if (category != null) {
            jdbc.update("DELETE FROM product_skus WHERE product_id IN (SELECT id FROM products WHERE category_id = ?)", category);
            jdbc.update("DELETE FROM products WHERE category_id = ?", category);
            jdbc.update("DELETE FROM categories WHERE id IN (?, ?)", category, department);
        }
        if (elasticsearch.indices().exists(request -> request.index(INDEX)).value()) {
            elasticsearch.indices().delete(request -> request.index(INDEX));
        }
    }

    /** Exercises PostgreSQL-to-ES synchronization, SKU-based sorting, and public visibility protection. */
    @Test
    void searchesAndRefreshesShopCards() throws Exception {
        department = jdbc.queryForObject("INSERT INTO categories (name) VALUES ('Search IT department') RETURNING id", Long.class);
        category = jdbc.queryForObject("INSERT INTO categories (name, parent_id) VALUES ('Search IT produce', ?) RETURNING id",
                Long.class, department);
        long apple = addProduct("Orchard Apple", "PUBLISHED", "SEARCH-APPLE", 5, 3, 7);
        long pear = addProduct("Orchard Pear", "PUBLISHED", "SEARCH-PEAR", 4, null, 0);
        addProduct("Orchard Hidden", "DRAFT", "SEARCH-HIDDEN", 1, null, 3);
        index.sync();

        mvc.perform(get(SEARCH).param("q", "orchard").param("categoryId", department.toString()).param("sort", "PRICE_ASC"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(apple)).andExpect(jsonPath("$.items[0].priceInCents").value(300))
                .andExpect(jsonPath("$.items[0].regularPriceInCents").value(500))
                .andExpect(jsonPath("$.items[1].id").value(pear)).andExpect(jsonPath("$.items[1].inStock").value(false));
        mvc.perform(get(SEARCH).param("inStock", "true").param("categoryId", category.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));

        jdbc.update("UPDATE product_skus SET available_stock = 10, sale_price = 2 WHERE code = 'SEARCH-PEAR'");
        index.sync();
        mvc.perform(get(SEARCH).param("inStock", "true").param("sort", "PRICE_ASC").param("categoryId", category.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(pear))
                .andExpect(jsonPath("$.items[0].priceInCents").value(200));
        jdbc.update("UPDATE products SET status = 'DRAFT' WHERE id = ?", apple);
        // The database visibility check applies even before the indexing worker catches up.
        mvc.perform(get(SEARCH).param("q", "apple").param("categoryId", category.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());

        jdbc.update("UPDATE categories SET enabled = false WHERE id = ?", department);
        index.sync();
        mvc.perform(get(SEARCH).param("categoryId", category.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        jdbc.update("UPDATE categories SET enabled = true WHERE id = ?", department);
        index.sync();
        mvc.perform(get(SEARCH).param("categoryId", category.toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].id").value(pear));
    }

    /** Keeps pages full and ordered when Elasticsearch still holds a batch of archived products. */
    @Test
    void paginatesVisibleProductsBeforeIndexCatchesUp() throws Exception {
        department = jdbc.queryForObject("INSERT INTO categories (name) VALUES ('Paging IT') RETURNING id", Long.class);
        category = jdbc.queryForObject("INSERT INTO categories (name, parent_id) VALUES ('Paging IT products', ?) RETURNING id",
                Long.class, department);
        var visibleIds = new ArrayList<Long>();
        for (int price = 1; price <= 43; price++) {
            long id = addProduct("Paging Item " + price, "PUBLISHED", "PAGING-IT-" + price, price, null, 1);
            if (price > 21) visibleIds.add(id);
        }
        long indexed = 0;
        // Other tests can leave valid index jobs ahead of this test's fixtures.
        for (int batch = 0; batch < 20 && indexed < 43; batch++) {
            index.sync();
            indexed = elasticsearch.count(query -> query.index(INDEX)
                    .query(match -> match.term(term -> term.field("categoryId").value(category)))).count();
        }
        assertThat(indexed).isEqualTo(43);
        jdbc.update("UPDATE products SET status = 'ARCHIVED' WHERE category_id = ? AND id < ?", category, visibleIds.getFirst());

        mvc.perform(get(SEARCH).param("categoryId", category.toString()).param("sort", "PRICE_ASC"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.items[0].id").value(visibleIds.getFirst()))
                .andExpect(jsonPath("$.items[19].id").value(visibleIds.get(19)))
                .andExpect(jsonPath("$.hasNext").value(true));
        mvc.perform(get(SEARCH).param("categoryId", category.toString()).param("sort", "PRICE_ASC").param("page", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(visibleIds.get(20)))
                .andExpect(jsonPath("$.items[1].id").value(visibleIds.getLast()))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    /** Checks incomplete product names and the shopper's actual singular search term against Elasticsearch. */
    @Test
    void completesProductNamesAndMatchesSingularAndPlural() throws Exception {
        department = jdbc.queryForObject("INSERT INTO categories (name) VALUES ('Suggestions IT') RETURNING id", Long.class);
        category = jdbc.queryForObject("INSERT INTO categories (name, parent_id) VALUES ('Suggestions produce', ?) RETURNING id",
                Long.class, department);
        long carrots = addProduct("Fresh Carrots", "PUBLISHED", "SUGGESTION-CARROT", 5, 3, 7);
        addProduct("Garden Carrots", "DRAFT", "SUGGESTION-HIDDEN-CARROT", 2, null, 3);
        index.sync();

        mvc.perform(get("/api/products/suggestions").param("q", "car"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(carrots))
                .andExpect(jsonPath("$[0].name").value("Fresh Carrots"))
                .andExpect(jsonPath("$[0].priceInCents").value(300));
        mvc.perform(get("/api/products/suggestions").param("q", "fresh car"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(carrots));

        for (String term : new String[]{"carrot", "carrots"}) {
            mvc.perform(get(SEARCH).param("q", term))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(carrots));
        }
        jdbc.update("UPDATE products SET status = 'DRAFT' WHERE id = ?", carrots);
        mvc.perform(get("/api/products/suggestions").param("q", "car"))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    }

    /** Adds a committed fixture whose insert triggers exercise the real indexing queue. */
    private long addProduct(String name, String status, String code, int price, Integer salePrice, int stock) {
        long id = jdbc.queryForObject("INSERT INTO products (category_id, name, status) VALUES (?, ?, ?) RETURNING id",
                Long.class, category, name, status);
        jdbc.update("""
                INSERT INTO product_skus (product_id, code, specifications, price, sale_price, available_stock)
                VALUES (?, ?, '{}', ?, ?, ?)
                """, id, code, price, salePrice, stock);
        return id;
    }
}
