package io.github.arsenihv.cs2ql.api;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The endpoints (docs/api.md). Each one hands its work to {@link QueryService} and returns JSON as engine wrote it. */
@RestController
@RequestMapping(path = "/api", produces = MediaType.APPLICATION_JSON_VALUE)
public class QueryController {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final QueryService service;
    private final UsageCounter usage;
    private final String examples;

    public QueryController(QueryService service, UsageCounter usage) {
        this.service = service;
        this.usage = usage;
        try (InputStream in = QueryController.class.getResourceAsStream("/examples.json")) {
            this.examples = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Body {@code {"query": "...", "dataset": "lp_..."}}, dataset optional. 200 with a result, 422 with errors. */
    @PostMapping(path = "/query", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> query(@RequestBody String body, HttpServletRequest request) {
        JsonNode req = parse(body);
        QueryService.Run run = service.run(text(req, "query"), text(req, "dataset"));
        count("query", run, request);
        return ResponseEntity.status(run.ok() ? 200 : 422).body(run.json());
    }

    /** Compile only: errors and warnings with positions, for the editor. */
    @PostMapping(path = "/check", consumes = MediaType.APPLICATION_JSON_VALUE)
    public String check(@RequestBody String body) {
        JsonNode req = parse(body);
        return service.check(text(req, "query"), text(req, "dataset"));
    }

    /** A permalink: the stored query, run again on its own dataset version. */
    @GetMapping("/r/{hash}/{version}")
    public ResponseEntity<String> permalink(@PathVariable String hash, @PathVariable String version,
                                            HttpServletRequest request) {
        String text = service.permalink(hash, version).orElseThrow(() -> QueryService.notFound(hash, version));
        QueryService.Run run = service.run(text, version);
        count("permalink", run, request);
        return ResponseEntity.ok().header("Cache-Control", "public, max-age=3600").body(run.json());
    }

    /** The matches behind a permalink's number, newest first. */
    @GetMapping("/r/{hash}/{version}/rows")
    public ResponseEntity<String> rows(@PathVariable String hash, @PathVariable String version,
                                       @RequestParam(defaultValue = "0") int offset,
                                       @RequestParam(defaultValue = "25") int limit) {
        return ResponseEntity.ok().header("Cache-Control", "public, max-age=3600")
                .body(service.rows(hash, version, offset, limit));
    }

    @GetMapping("/examples")
    public String examples() {
        return examples;
    }

    /** Team search for the question builder: {@code ?q=vit}, optionally {@code &dataset=lp_...}. */
    @GetMapping("/teams")
    public String teams(@RequestParam String q, @RequestParam(required = false) String dataset) {
        return service.teams(q, dataset);
    }

    /** Maps, tiers, formats and the date range of a dataset version, for the question builder. */
    @GetMapping("/catalog")
    public String catalog(@RequestParam(required = false) String dataset) {
        return service.catalog(dataset);
    }

    @GetMapping("/datasets")
    public String datasets() {
        return service.datasets();
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<String> refused(ApiException e) {
        return error(e.status(), e.code(), e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<String> failed(IllegalStateException e) {
        // The cause stays in the server log; visitors get no database details.
        org.slf4j.LoggerFactory.getLogger(QueryController.class).error("Request failed", e);
        return error(500, "internal", "Something went wrong on the server.");
    }

    static ResponseEntity<String> error(int status, String code, String message) {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode err = root.putObject("error");
        err.put("code", code);
        err.put("message", message);
        return ResponseEntity.status(HttpStatus.valueOf(status)).contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(root));
    }

    private void count(String kind, QueryService.Run run, HttpServletRequest request) {
        usage.record(kind, run.result(), request.getRemoteAddr(), request.getHeader("User-Agent"));
    }

    private JsonNode parse(String body) {
        if (body.length() > service.maxLength() * 4 + 1000) {
            throw new ApiException(413, "query_too_long", "The request is too large");
        }
        try {
            JsonNode node = JSON.readTree(body);
            if (!node.isObject()) {
                throw new ApiException(400, "bad_request", "Send a JSON object with a \"query\" field");
            }
            return node;
        } catch (tools.jackson.core.JacksonException e) {
            throw new ApiException(400, "bad_request", "The body isn't valid JSON");
        }
    }

    private static String text(JsonNode req, String field) {
        JsonNode v = req.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }
}
