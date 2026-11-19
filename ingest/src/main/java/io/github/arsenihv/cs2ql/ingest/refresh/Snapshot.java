package io.github.arsenihv.cs2ql.ingest.refresh;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.stream.Stream;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The manifest of one refresh: exactly what a dataset version was built from. With the revision store and the
 * team-code expansions, it rebuilds the version offline, byte for byte.
 *
 * @param listedAt   when the live listing ran (UTC, ISO-8601)
 * @param movesUntil the move log was read up to this time; the next refresh reads on from here
 * @param events     CS2 event titles with their shortened categories (tier, LAN, status), sorted
 * @param pages      match page titles with their page and revision ids
 * @param timezones  the revision of {@code Module:Timezone/Data} on the commons wiki
 * @param moves      every page move since CS2's release in namespace 0, oldest first
 * @param schema     the dataset version built from it, e.g. lp_1a2b3c4d5e6f
 * @param teamRedirects team page titles the move log renamed that the wiki redirected when the snapshot was built,
 *                   with their targets ({@link Redirects}); null until the build has checked them
 */
public record Snapshot(String listedAt, String movesUntil, SortedMap<String, List<String>> events,
                       SortedMap<String, Page> pages, Page timezones, List<Moves.Move> moves, String schema,
                       SortedMap<String, String> teamRedirects) {

    /** A page and the revision it was read at. */
    public record Page(long pageId, long revId) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    public Snapshot withSchema(String schema) {
        return new Snapshot(listedAt, movesUntil, events, pages, timezones, moves, schema, teamRedirects);
    }

    public Snapshot withTeamRedirects(SortedMap<String, String> redirects) {
        return new Snapshot(listedAt, movesUntil, events, pages, timezones, moves, schema, redirects);
    }

    public void write(Path file) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, JSON.writeValueAsString(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Snapshot read(Path file) {
        try {
            return JSON.readValue(Files.readString(file, StandardCharsets.UTF_8), Snapshot.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The snapshot with the latest listing time in {@code dir}, or null when there is none yet. */
    public static Snapshot latest(Path dir) {
        if (!Files.isDirectory(dir)) {
            return null;
        }
        List<Snapshot> all = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().forEach(f -> all.add(read(f)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Snapshot latest = null;
        for (Snapshot s : all) {
            if (latest == null || s.listedAt().compareTo(latest.listedAt()) > 0) {
                latest = s;
            }
        }
        return latest;
    }
}
