package com.marketplace.category.api;

import com.marketplace.support.TestDatabaseGuard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;

import java.util.Map;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Exercises HTTP behavior against real PostgreSQL, including committed writes. */
@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestDatabaseGuard.class)
class CategoryApiTest {
    private static final String API = "/api/admin/categories";
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;

    /** Refuses cleanup outside a dedicated test database, then resets category fixtures. */
    @BeforeEach
    void resetCategories() {
        String database = jdbc.queryForObject("SELECT current_database()", String.class);
        assertThat(database).isEqualTo("marketplace_test");
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("marketplace_test");
        // Remove leaves first so the parent foreign key remains valid during cleanup.
        while (jdbc.update("""
                DELETE FROM categories category
                WHERE NOT EXISTS (SELECT 1 FROM categories child WHERE child.parent_id = category.id)
                """) > 0) {
            // Each pass exposes the next level of parents.
        }
    }

    /** Verifies create, read, rename, disable, immutable identity and delete behavior. */
    @Test
    void managesCategoryLifecycle() throws Exception {
        JsonNode created = create("  Footwear  ");
        long id = created.get("id").asLong();
        assertThat(created.has("code")).isFalse();
        assertThat(created.get("name").asText()).isEqualTo("Footwear");
        assertThat(created.has("sortOrder")).isFalse();
        mvc.perform(get(API + "/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.parentId").isEmpty());
        mvc.perform(put(API + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Shoes\",\"enabled\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.id").value(id));
        mvc.perform(get(API)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Shoes"));
        mvc.perform(delete(API + "/" + id)).andExpect(status().isNoContent());
        mvc.perform(get(API + "/" + id)).andExpect(status().isNotFound());
    }

    /** Allows a subcategory and rejects attempts to create a third level. */
    @Test
    void managesCategoryTree() throws Exception {
        long root = create("Food").get("id").asLong();
        String body = json.writeValueAsString(Map.of("name", "Frozen Food",
                "parentId", root, "enabled", true));
        String response = mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.parentId").value(root))
                .andReturn().getResponse().getContentAsString();
        long child = json.readTree(response).get("id").asLong();
        assertThat(child).isNotEqualTo(root);
        String grandchild = json.writeValueAsString(Map.of("name", "Dumplings",
                "parentId", child, "enabled", true));
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(grandchild))
                .andExpect(status().isBadRequest());
        mvc.perform(put(API + "/" + child).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Frozen Food\",\"enabled\":true,\"parentId\":" + child + "}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Orphan\",\"enabled\":true,\"parentId\":" + Long.MAX_VALUE + "}"))
                .andExpect(status().isNotFound());
        mvc.perform(delete(API + "/" + root)).andExpect(status().isConflict());
    }

    /** Exposes only enabled departments and children whose department is enabled. */
    @Test
    void storefrontHidesDisabledCategoriesAndTheirChildren() throws Exception {
        long visible = create("Meat & Seafood").get("id").asLong();
        long hidden = create("Bakery").get("id").asLong();
        jdbc.update("UPDATE categories SET enabled = false WHERE id = ?", hidden);
        jdbc.update("INSERT INTO categories (name, parent_id, enabled) VALUES (?, ?, ?)", "Pork", visible, true);
        jdbc.update("INSERT INTO categories (name, parent_id, enabled) VALUES (?, ?, ?)", "Beef", visible, false);
        jdbc.update("INSERT INTO categories (name, parent_id, enabled) VALUES (?, ?, ?)", "Bread", hidden, true);

        mvc.perform(get("/api/categories")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].name").value("Meat & Seafood"))
                .andExpect(jsonPath("$[1].name").value("Pork"))
                .andExpect(jsonPath("$[1].parentId").value(visible))
                .andExpect(jsonPath("$[1].enabled").doesNotExist());
    }

    /** Verifies name ordering rather than creation order. */
    @Test
    void listsCategoriesInNameOrder() throws Exception {
        create("Tents");
        create("Shoes");
        create("Bags");
        mvc.perform(get(API)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Bags"))
                .andExpect(jsonPath("$[1].name").value("Shoes"))
                .andExpect(jsonPath("$[2].name").value("Tents"));
    }

    /** Checks normalized uniqueness and confirms a rejected rename leaves old data intact. */
    @Test
    void rejectsDuplicateNames() throws Exception {
        JsonNode first = create("Shoes");
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content(payload(" shoes "))).andExpect(status().isConflict());
        JsonNode second = create("Bags");
        mvc.perform(put(API + "/" + second.get("id").asLong()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"SHOES\",\"enabled\":true}"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM categories", Integer.class)).isEqualTo(2);
        mvc.perform(get(API + "/" + second.get("id").asLong()))
                .andExpect(jsonPath("$.name").value("Bags"));
        assertThat(first.get("name").asText()).isEqualTo("Shoes");
    }

    /** Rejects malformed fields and removed template fields without inserting rows. */
    @Test
    void rejectsInvalidInput() throws Exception {
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content(payload("   ")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.name").exists());
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"X\",\"attributeTemplate\":\"UNKNOWN\",\"enabled\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM categories", Integer.class)).isZero();
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"OLD\",\"name\":\"Stable\",\"enabled\":true}"))
                .andExpect(status().isBadRequest());
        JsonNode category = create("Stable");
        mvc.perform(put(API + "/" + category.get("id").asLong()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"CHANGED\",\"name\":\"Stable\",\"enabled\":true}"))
                .andExpect(status().isBadRequest());
    }

    /** Rejects the removed manual priority field rather than silently ignoring it. */
    @Test
    void rejectsRemovedSortOrder() throws Exception {
        JsonNode category = create("Shoes");
        mvc.perform(put(API + "/" + category.get("id").asLong()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Shoes\",\"enabled\":true,\"sortOrder\":1}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema = 'public' AND table_name = 'categories' AND column_name = 'sort_order'", Integer.class)).isZero();
    }

    /** Missing rows and invalid IDs produce explicit client errors. */
    @Test
    void handlesMissingResources() throws Exception {
        mvc.perform(get(API + "/0")).andExpect(status().isNotFound());
        mvc.perform(delete(API + "/0")).andExpect(status().isNotFound());
        mvc.perform(put(API + "/0").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Missing\",\"enabled\":true}"))
                .andExpect(status().isNotFound());
        mvc.perform(get(API + "/invalid")).andExpect(status().isBadRequest());
    }

    /** Two simultaneous inserts with one name must yield one creation and one conflict. */
    @Test
    void databaseProtectsConcurrentDuplicateCreation() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // Start both HTTP requests together to exercise the unique constraint, not a precheck.
            Callable<Integer> request = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                        .content(payload("Same"))).andReturn().getResponse().getStatus();
            };
            Future<Integer> first = executor.submit(request);
            Future<Integer> second = executor.submit(request);
            assertThat(java.util.List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM categories", Integer.class)).isEqualTo(1);
    }

    /** Creates a fixture through the public HTTP contract and parses its generated ID. */
    private JsonNode create(String name) throws Exception {
        String response = mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                .content(payload(name))).andExpect(status().isCreated())
                .andExpect(header().exists("Location")).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    /** Builds a complete valid creation request, overriding only the supplied fixture fields. */
    private String payload(String name) throws Exception {
        return json.writeValueAsString(Map.of("name", name,
                "enabled", true));
    }
}
