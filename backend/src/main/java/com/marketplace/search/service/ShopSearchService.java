package com.marketplace.search.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.marketplace.search.api.ShopSearchPage;
import com.marketplace.search.persistence.CatalogSearchDocument;
import com.marketplace.search.persistence.CatalogSearchMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ShopSearchService {
    private static final int PAGE_SIZE = 20;
    private final ElasticsearchClient elasticsearch;
    private final CatalogSearchMapper catalog;
    private final ShopCardMapper cards;
    private final String index;

    /** Supplies the search client and visibility check used for public listing pages. */
    public ShopSearchService(ElasticsearchClient elasticsearch, CatalogSearchMapper catalog, ShopCardMapper cards,
                             @Value("${marketplace.search.index}") String index) {
        this.elasticsearch = elasticsearch;
        this.catalog = catalog;
        this.cards = cards;
        this.index = index;
    }

    /** Finds shopper-visible cards using the selected search scope, ordering and page. */
    public ShopSearchPage search(String term, Long categoryId, boolean inStock, Sort sort, int page) {
        return find(term, categoryId, inStock, sort, (page - 1) * PAGE_SIZE, PAGE_SIZE);
    }

    /** Returns up to five product previews for the text entered in the header. */
    public List<ShopSearchPage.Card> suggest(String term) {
        if (term.isBlank()) return List.of();
        return find(term, null, false, Sort.RELEVANCE, 0, 5).items();
    }

    /** Shares matching and visibility rules between small suggestions and full search pages. */
    private ShopSearchPage find(String term, Long categoryId, boolean inStock, Sort sort, int offset, int limit) {
        var query = new BoolQuery.Builder();
        if (!term.isBlank()) {
            String keyword = term.strip();
            // Prefer full words while still matching a shopper's unfinished last word.
            query.must(clause -> clause.bool(text -> text
                    .should(item -> item.multiMatch(match -> match.query(keyword).fields("name^4", "description")
                            .operator(Operator.And)))
                    .should(item -> item.multiMatch(match -> match.query(keyword).type(TextQueryType.BoolPrefix)
                            .fields("nameSuggest", "nameSuggest._2gram", "nameSuggest._3gram").operator(Operator.And)))
                    .minimumShouldMatch("1")));
        }
        if (categoryId != null) {
            query.filter(clause -> clause.bool(category -> category
                    .should(item -> item.term(exact -> exact.field("categoryId").value(categoryId)))
                    .should(item -> item.term(exact -> exact.field("departmentId").value(categoryId)))
                    .minimumShouldMatch("1")));
        }
        if (inStock) query.filter(clause -> clause.term(exact -> exact.field("inStock").value(true)));

        var criteria = query.build();
        var primaryOrder = switch (sort) {
            case RELEVANCE -> SortOptions.of(order -> order.score(score -> score.order(SortOrder.Desc)));
            case PRICE_ASC -> SortOptions.of(order -> order.field(price -> price.field("priceInCents").order(SortOrder.Asc)));
            case PRICE_DESC -> SortOptions.of(order -> order.field(price -> price.field("priceInCents").order(SortOrder.Desc)));
        };
        var orderBy = List.of(primaryOrder, SortOptions.of(order -> order.field(id -> id.field("id").order(SortOrder.Desc))));
        int batchSize = Math.min(offset + limit + 1, 250);
        int remainingBeforePage = offset;
        List<FieldValue> after = List.of();
        var items = new ArrayList<ShopSearchPage.Card>(limit);
        do {
            var request = new SearchRequest.Builder().index(index).query(clause -> clause.bool(criteria))
                    .size(batchSize).sort(orderBy).trackTotalHits(total -> total.enabled(false));
            if (!after.isEmpty()) request.searchAfter(after);
            var hits = fetchHits(request.build());
            var documents = hits.stream().map(Hit::source).filter(Objects::nonNull).toList();
            if (!documents.isEmpty()) {
                // Count only current public products when applying the offset and looking for another page.
                var visible = new HashSet<>(catalog.findVisibleIds(documents.stream().map(CatalogSearchDocument::id).toList()));
                for (var document : documents) {
                    if (!visible.contains(document.id())) continue;
                    if (remainingBeforePage > 0) remainingBeforePage--;
                    else if (items.size() == limit) return new ShopSearchPage(items, true);
                    else items.add(cards.toCard(document));
                }
            }
            if (hits.size() < batchSize) break;
            after = hits.getLast().sort();
            batchSize = 250;
        } while (!after.isEmpty());
        return new ShopSearchPage(items, false);
    }

    /** Reads one bounded batch and translates Elasticsearch outages into the storefront's retryable error. */
    private List<Hit<CatalogSearchDocument>> fetchHits(SearchRequest request) {
        try {
            return elasticsearch.search(request, CatalogSearchDocument.class).hits().hits();
        } catch (IOException | ElasticsearchException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Product search is temporarily unavailable.", exception);
        }
    }

    /** Lists the ordering modes accepted by the storefront. */
    public enum Sort { RELEVANCE, PRICE_ASC, PRICE_DESC }
}
