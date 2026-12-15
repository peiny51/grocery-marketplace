package com.marketplace.search.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import com.marketplace.search.persistence.CatalogSearchMapper;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CatalogIndexSync {
    private final ElasticsearchClient elasticsearch;
    private final CatalogSearchMapper catalog;
    private final String index;
    private final TransactionTemplate indexBootstrap;

    /** Receives the Elasticsearch connection and committed catalog queue. */
    public CatalogIndexSync(ElasticsearchClient elasticsearch, CatalogSearchMapper catalog, PlatformTransactionManager transactions,
                            @Value("${marketplace.search.index}") String index) {
        this.elasticsearch = elasticsearch;
        this.catalog = catalog;
        this.index = index;
        indexBootstrap = new TransactionTemplate(transactions);
        indexBootstrap.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Indexes a bounded batch and rolls back job acknowledgements if Elasticsearch fails. */
    @Transactional(rollbackFor = IOException.class)
    public void sync() throws IOException {
        if (!elasticsearch.indices().exists(request -> request.index(index)).value()) {
            // Persist the rebuild work before a remote create that may succeed even if its response is lost.
            indexBootstrap.executeWithoutResult(transaction -> catalog.enqueueAll());
            createIndex();
        }
        var ids = catalog.claim();
        if (ids.isEmpty()) return;

        var batch = new BulkRequest.Builder().index(index);
        for (long id : ids) {
            String key = Long.toString(id);
            var document = catalog.findVisibleProduct(id);
            // The work item remains even if the underlying product was deleted.
            if (document == null) {
                batch.operations(operation -> operation.delete(delete -> delete.id(key)));
            } else {
                batch.operations(operation -> operation.index(write -> write.id(key).document(document)));
            }
        }
        var result = elasticsearch.bulk(batch.build());
        for (BulkResponseItem item : result.items()) {
            if (item.error() != null) {
                throw new IOException("Search index rejected a catalog update: " + item.error().type());
            }
        }
        elasticsearch.indices().refresh(request -> request.index(index));
        catalog.acknowledge(ids);
    }

    /** Sets field types before the first product so empty indexes can still be searched and sorted. */
    private void createIndex() throws IOException {
        elasticsearch.indices().create(request -> request.index(index)
                .settings(settings -> settings.numberOfShards("1").numberOfReplicas("0"))
                .mappings(mapping -> mapping
                        .properties("id", field -> field.long_(longField -> longField))
                        .properties("categoryId", field -> field.long_(longField -> longField))
                        .properties("departmentId", field -> field.long_(longField -> longField))
                        .properties("name", field -> field.text(text -> text.analyzer("english")))
                        .properties("nameSuggest", field -> field.searchAsYouType(suggest -> suggest))
                        .properties("description", field -> field.text(text -> text.analyzer("english")))
                        .properties("imageKey", field -> field.keyword(keyword -> keyword))
                        .properties("priceInCents", field -> field.long_(longField -> longField))
                        .properties("regularPriceInCents", field -> field.long_(longField -> longField))
                        .properties("inStock", field -> field.boolean_(booleanField -> booleanField))));
    }
}
