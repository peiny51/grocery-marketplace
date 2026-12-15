package com.marketplace.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Exposes the local checkout demonstrations to the store administrator. */
@Profile("dev")
@ConditionalOnProperty(name = "marketplace.test-page.enabled", havingValue = "true")
@RestController
@RequestMapping("/api/admin/test")
public class CheckoutTestController {
    private static final Logger LOG = LoggerFactory.getLogger(CheckoutTestController.class);
    private static final String REPORT_PREFIX = "CHECKOUT_TEST_REPORT ";
    private final ObjectMapper json;
    private final Path projectRoot;
    private final Map<Scenario, Run> latest = new EnumMap<>(Scenario.class);

    /** Resolves the repository-owned script from a server-side path. */
    public CheckoutTestController(ObjectMapper json, @Value("${marketplace.test-page.project-root:..}") String root) {
        this.json = json;
        projectRoot = Path.of(root).toAbsolutePath().normalize();
        for (var scenario : Scenario.values()) latest.put(scenario, new Run(State.IDLE, null));
    }

    /** Returns all scenario states from the same point in time for the page to poll. */
    @GetMapping
    public synchronized Map<String, Run> statuses() {
        return latest.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                entry -> entry.getKey().argument, Map.Entry::getValue));
    }

    /** Returns the selected scenario's state without starting another test. */
    @GetMapping("/{name}")
    public synchronized Run status(@PathVariable String name) {
        return latest.get(scenario(name));
    }

    /** Starts one background run and rejects concurrent submissions on this server. */
    @PostMapping("/{name}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public synchronized Run start(@PathVariable String name) {
        Scenario scenario = scenario(name);
        // The scenarios share the test database, and the two HTTP scenarios use the same temporary ports.
        if (latest.values().stream().anyMatch(run -> run.state() == State.RUNNING)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An engineering test is already running.");
        }
        Run running = new Run(State.RUNNING, null);
        latest.put(scenario, running);
        Thread.startVirtualThread(() -> execute(scenario));
        return running;
    }

    /** Maps the URL to a fixed scenario and rejects arbitrary executable arguments. */
    private static Scenario scenario(String name) {
        return switch (name) {
            case "checkout" -> Scenario.CHECKOUT;
            case "rate-limit" -> Scenario.RATE_LIMIT;
            case "rabbitmq-expiry" -> Scenario.RABBITMQ_EXPIRY;
            case "rabbitmq-retry" -> Scenario.RABBITMQ_RETRY;
            case "flash-burst" -> Scenario.FLASH_BURST;
            case "search-load" -> Scenario.SEARCH_LOAD;
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Engineering test not found.");
        };
    }

    /** Runs the fixed script with a deadline and exposes only its structured result. */
    private void execute(Scenario scenario) {
        Run result;
        try {
            JsonNode report = runScenario(scenario);
            boolean passed = scenario != Scenario.SEARCH_LOAD || report.path("workloadMet").asBoolean();
            result = new Run(passed ? State.PASSED : State.FAILED, report);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            result = new Run(State.FAILED, null);
        } catch (IOException | RuntimeException failure) {
            LOG.warn("Checkout demo failed: {}", failure.getMessage());
            result = new Run(State.FAILED, null);
        }
        synchronized (this) {
            latest.put(scenario, result);
        }
    }

    /** Captures output privately and reads the report only after the runner exits successfully. */
    private JsonNode runScenario(Scenario scenario) throws IOException, InterruptedException {
        Path output = Files.createTempFile("marketplace-checkout-result-", ".log");
        Process process = null;
        try {
            process = command(scenario)
                    .redirectErrorStream(true)
                    .redirectOutput(output.toFile())
                    .start();
            long timeout = scenario.testSelection == null ? 100 : 140;
            if (!process.waitFor(timeout, TimeUnit.SECONDS) || process.exitValue() != 0) {
                List<String> lines = Files.readAllLines(output);
                String diagnostic = lines.isEmpty() ? "No process output" : lines.getLast();
                String logPath = lines.stream().filter(line -> line.startsWith("Demo logs: ")).findFirst().orElse("");
                throw new IOException(diagnostic + " " + logPath);
            }
            List<String> lines = Files.readAllLines(output);
            String report = lines.getLast();
            if (scenario.testSelection != null || scenario == Scenario.SEARCH_LOAD) {
                report = lines.stream().filter(line -> line.startsWith(REPORT_PREFIX)).findFirst()
                        .map(line -> line.substring(REPORT_PREFIX.length()))
                        .orElseThrow(() -> new IOException("The test completed without a report."));
            }
            return json.readTree(report);
        } finally {
            try {
                if (process != null && process.isAlive()) {
                    process.destroy();
                    if (!process.waitFor(15, TimeUnit.SECONDS)) {
                        process.descendants().forEach(ProcessHandle::destroyForcibly);
                        process.destroyForcibly();
                    }
                }
            } finally {
                Files.deleteIfExists(output);
            }
        }
    }

    /** Selects the fixed local workload, HTTP runner, or Maven integration test. */
    private ProcessBuilder command(Scenario scenario) throws IOException {
        if (scenario == Scenario.SEARCH_LOAD) return searchLoadCommand();
        if (scenario.testSelection == null) {
            return new ProcessBuilder("python3", projectRoot.resolve("deploy/nginx/checkout-demo.py").toString(),
                    scenario.argument);
        }
        Path backend = projectRoot.resolve("backend");
        var process = new ProcessBuilder(backend.resolve("mvnw").toString(), "-B", "-ntp", "-q",
                "-Dtest=" + scenario.testSelection, "-Dmarketplace.test-page.report=true",
                "-Dspring.datasource.url=jdbc:postgresql://127.0.0.1:5432/marketplace_test",
                "-Dspring.datasource.username=marketplace_test",
                "-Dspring.data.redis.url=redis://127.0.0.1:6379/15",
                "-Dspring.rabbitmq.host=127.0.0.1", "-Dspring.rabbitmq.port=5672",
                "-Dspring.rabbitmq.virtual-host=marketplace_test", "-Dspring.rabbitmq.listener.simple.concurrency=1",
                "-Dmarketplace.mail.enabled=false", "test");
        process.directory(backend.toFile());
        process.environment().put("RUN_RABBITMQ_IT", "true");
        return process;
    }

    /** Runs k6 with no network telemetry and retains its latest raw report under the ignored runtime directory. */
    private ProcessBuilder searchLoadCommand() throws IOException {
        Path loadDirectory = projectRoot.resolve("deploy/k6");
        Path runtime = Files.createDirectories(loadDirectory.resolve("run"));
        Path bundledK6 = runtime.resolve("bin/k6");
        var process = new ProcessBuilder(Files.isExecutable(bundledK6) ? bundledK6.toString() : "k6",
                "run", "--quiet", "--no-color", "--no-usage-report", loadDirectory.resolve("search-baseline.js").toString());
        process.environment().put("MARKETPLACE_K6_SUMMARY_PATH", runtime.resolve("search-summary.json").toString());
        process.environment().put("NO_PROXY", "127.0.0.1,localhost");
        return process;
    }

    /** Describes the lifecycle of the most recent local check. */
    public enum State { IDLE, RUNNING, PASSED, FAILED }

    /** Returns a snapshot for the browser to poll. */
    public record Run(State state, JsonNode report) { }

    /** Enumerates the fixed local scenarios accepted by the runner. */
    private enum Scenario {
        CHECKOUT("checkout", null),
        RATE_LIMIT("rate-limit", null),
        RABBITMQ_EXPIRY("rabbitmq-expiry", "OrderExpiryIntegrationTest#expiresDeliveryAndReleasesStockOnlyOnce"),
        RABBITMQ_RETRY("rabbitmq-retry", "OrderExpiryIntegrationTest#retriesUnconfirmedEventAfterBrokerConnectionRecovers"),
        FLASH_BURST("flash-burst", "FlashDealIntegrationTest#twentyShoppersReserveOnlyFiveUnits"),
        SEARCH_LOAD("search-load", null);

        private final String argument;
        private final String testSelection;

        /** Binds the public scenario name and its optional Maven test selector. */
        Scenario(String argument, String testSelection) {
            this.argument = argument;
            this.testSelection = testSelection;
        }
    }
}
