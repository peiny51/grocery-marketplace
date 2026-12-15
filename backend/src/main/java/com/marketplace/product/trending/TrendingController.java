package com.marketplace.product.trending;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Accepts anonymous browsing events and exposes the public view ranking. */
@RestController
@RequestMapping("/api/products")
public class TrendingController {
    private final TrendingService trending;

    /** Receives the service that stores and reads view counts. */
    public TrendingController(TrendingService trending) {
        this.trending = trending;
    }

    /** Records a JSON view event after a shopper enters a visible product detail page. */
    @PostMapping(value = "/{id}/views", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void view(@PathVariable @Positive long id, @Valid @RequestBody View event) {
        trending.record(id, event.browserId());
    }

    /** Lists today's most-viewed public products in descending order. */
    @GetMapping("/trending")
    public List<TrendingService.Item> list() {
        return trending.list();
    }

    /** Carries the anonymous browser UUID used to deduplicate repeat loads. */
    public record View(@NotNull UUID browserId) { }
}
