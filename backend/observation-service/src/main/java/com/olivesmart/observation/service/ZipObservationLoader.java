package com.olivesmart.observation.service;

import org.postgresql.PGConnection;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Streams ZIP members straight into PostgreSQL temporary staging tables.
 * No archive extraction, in-memory CSV list, or per-row Hibernate inserts.
 */
@Component
public class ZipObservationLoader {
    private static final long MAX_UNCOMPRESSED = 1_500_000_000L;
    private static final int MAX_ENTRIES = 100;
    private static final String PIXEL_COPY =
        "COPY stage_pixel FROM STDIN WITH (FORMAT csv, HEADER MATCH, ENCODING 'UTF8')";
    private static final String LOG_COPY =
        "COPY stage_log FROM STDIN WITH (FORMAT csv, HEADER MATCH, ENCODING 'UTF8')";

    public void load(Connection connection, Path archive, UUID datasetId,
                     UUID areaId, UUID jobId) throws IOException, SQLException {
        if (connection.getAutoCommit()) {
            throw new IllegalStateException("Import requires an explicit transaction");
        }
        executeResource(connection, "sql/import_prepare.sql");
        try (var statement = connection.prepareStatement(
                "INSERT INTO import_context(dataset_id,area_id,job_id) VALUES (?,?,?)")) {
            statement.setObject(1, datasetId);
            statement.setObject(2, areaId);
            statement.setObject(3, jobId);
            statement.executeUpdate();
        }

        var copyManager = connection.unwrap(PGConnection.class).getCopyAPI();
        long loaded = 0;
        int files = 0;
        boolean logSeen = false;
        // The budget is shared by all consumed members, not trusted ZIP metadata alone.
        long[] remaining = {MAX_UNCOMPRESSED};
        var seen = new HashSet<String>();
        try (var zip = new ZipFile(archive.toFile(), StandardCharsets.UTF_8)) {
            if (zip.size() > MAX_ENTRIES) {
                throw new IOException("Archive has too many members");
            }
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String path = entry.getName().replace('\\','/');
                if (path.startsWith("/") || path.matches("^[A-Za-z]:.*")
                        || java.util.Arrays.asList(path.split("/")).contains("..")) {
                    throw new IOException("Unsafe ZIP path");
                }
                String name = path.substring(path.lastIndexOf('/') + 1)
                                  .toLowerCase(Locale.ROOT);
                if (path.contains("__MACOSX") || name.startsWith(".")) continue;
                boolean isPixel = name.matches("olive_pixels_[0-9]{4}_part[0-9]+\\.csv");
                boolean isLog = name.equals("olive_weeks_log.csv");
                if (!isPixel && !isLog) continue;
                if (!seen.add(name)) throw new IOException("Duplicate CSV member: " + name);
                long size = entry.getSize();
                if (size < 0 || size > remaining[0]) {
                    throw new IOException("Uncompressed ZIP budget exceeded");
                }
                try (InputStream stream = new BudgetInputStream(zip.getInputStream(entry), remaining)) {
                    if (isPixel) {
                        loaded += copyManager.copyIn(PIXEL_COPY, stream, 65_536);
                        files++;
                    } else {
                        if (logSeen) throw new IOException("Multiple acquisition logs");
                        copyManager.copyIn(LOG_COPY, stream, 65_536);
                        logSeen = true;
                    }
                }
            }
        }
        if (files == 0 || loaded == 0) {
            throw new IOException("No olive_pixels_YYYY_partN.csv records found");
        }
        executeResource(connection, "sql/import_finalize.sql");
    }

    private static void executeResource(Connection connection, String path)
            throws IOException, SQLException {
        String sql = new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static final class BudgetInputStream extends FilterInputStream {
        private final long[] remaining;
        BudgetInputStream(InputStream in, long[] remaining) {
            super(in);
            this.remaining = remaining;
        }
        private void account(int count) throws IOException {
            if (count > 0) {
                remaining[0] -= count;
                if (remaining[0] < 0) throw new IOException("Uncompressed ZIP budget exceeded");
            }
        }
        @Override public int read() throws IOException {
            int value = in.read();
            account(value == -1 ? 0 : 1);
            return value;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            int count = in.read(b, off, len);
            account(count);
            return count;
        }
    }
}
