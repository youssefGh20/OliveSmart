package com.olivesmart.observation.service;

import com.olivesmart.observation.dto.DatasetSummary;
import com.olivesmart.observation.dto.ImportStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

@Service
public class ObservationImportService {
    private static final Logger log = LoggerFactory.getLogger(ObservationImportService.class);
    private static final long MAX_UPLOAD = 250L * 1024 * 1024;
    private static final String STATUS_SELECT = """
        SELECT j.id, j.status, j.error_code, j.error_message,
               d.id AS dataset_id,d.area_id,d.status AS dataset_status,
               d.row_count,d.valid_count,d.pixel_count,d.from_year,d.to_year
        FROM import_job j JOIN dataset_version d ON d.id=j.dataset_version_id
        """;

    private final JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final TransactionTemplate transaction;
    private final ThreadPoolTaskExecutor executor;
    private final ZipObservationLoader loader;
    private final Path stagingDirectory;

    public ObservationImportService(JdbcTemplate jdbc, DataSource dataSource,
            @Qualifier("observationImportExecutor") ThreadPoolTaskExecutor executor,
            ZipObservationLoader loader,
            @Value("${olivesmart.import.staging-dir:data/import-staging}") String stagingDir) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.executor = executor;
        this.loader = loader;
        this.stagingDirectory = Path.of(stagingDir).toAbsolutePath().normalize();
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
    }

    private record Reservation(UUID jobId, UUID datasetId, boolean shouldRun) {}

    public ImportStatus submit(MultipartFile file, UUID areaId) throws IOException {
        String filename = file.getOriginalFilename();
        if (file.isEmpty() || filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".zip"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload a ZIP archive");
        if (file.getSize() > MAX_UPLOAD)
            throw new ResponseStatusException(HttpStatus.valueOf(413), "ZIP exceeds 250 MiB");
        if (jdbc.queryForObject("SELECT count(*) FROM study_area WHERE id=?", Long.class, areaId) == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown study area");

        filename = filename.replace('\\','/');
        filename = filename.substring(filename.lastIndexOf('/')+1);
        filename = filename.substring(0, Math.min(filename.length(),250));

        // Upload must outlive the HTTP request: copy into a dedicated private staging directory.
        Files.createDirectories(stagingDirectory);
        Path archive = stagingDirectory.resolve("olivesmart-import-" + UUID.randomUUID() + ".zip").normalize();
        boolean workerOwnsFile = false;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(file.getInputStream(), md);
                 var out = Files.newOutputStream(archive, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                in.transferTo(out);
            }
            String sha256 = HexFormat.of().formatHex(md.digest());
            final String displayName = filename;
            Reservation reservation = transaction.execute(
                status -> reserve(areaId,sha256,displayName));
            if (reservation == null) throw new IllegalStateException("No import reservation");
            if (reservation.shouldRun()) {
                try {
                    executor.execute(() -> runImport(archive, reservation, areaId));
                    workerOwnsFile = true;
                } catch (RejectedExecutionException ex) {
                    fail(reservation, "QUEUE_FULL", "Importer busy; retry this archive later");
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                            "Importer is busy; retry this archive later");
                }
            }
            return getStatus(reservation.jobId());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        } finally {
            if (!workerOwnsFile) deleteFile(archive);
        }
    }

    private Reservation reserve(UUID areaId, String hash, String filename) {
        UUID candidate = UUID.randomUUID();
        int inserted = jdbc.update("""
            INSERT INTO dataset_version(id,area_id,sha256,status)
            VALUES (?,?,?,'STAGING') ON CONFLICT(area_id,sha256) DO NOTHING
            """, candidate,areaId,hash);
        var dataset = jdbc.queryForMap("""
            SELECT id,status FROM dataset_version
            WHERE area_id=? AND sha256=? FOR UPDATE
            """, areaId,hash);
        UUID datasetId = (UUID) dataset.get("id");
        String state = (String) dataset.get("status");

        if (inserted == 0 && !"FAILED".equals(state)) {
            UUID existing = jdbc.queryForObject("""
                SELECT id FROM import_job WHERE dataset_version_id=?
                ORDER BY created_at DESC,id DESC LIMIT 1
                """, UUID.class,datasetId);
            return new Reservation(existing,datasetId,false);
        }
        if ("FAILED".equals(state)) {
            jdbc.update("""
                UPDATE dataset_version SET status='STAGING',ready_at=NULL
                WHERE id=?
                """,datasetId);
        }
        UUID job = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO import_job(id,dataset_version_id,original_filename,status)
            VALUES (?,?,?,'QUEUED')
            """,job,datasetId,filename);
        return new Reservation(job,datasetId,true);
    }

    private void runImport(Path archive, Reservation reservation, UUID areaId) {
        try {
            jdbc.update("""
                UPDATE import_job SET status='RUNNING',started_at=now()
                WHERE id=? AND status='QUEUED'
                """, reservation.jobId());

            // Explicit same-connection transaction; COPY and temporary tables
            // must never use different Hikari pool connections.
            try (var connection = dataSource.getConnection()) {
                connection.setAutoCommit(false);
                try {
                    loader.load(connection,archive,reservation.datasetId(),areaId,reservation.jobId());
                    connection.commit();
                } catch (Exception e) {
                    connection.rollback();
                    throw e;
                }
            }
        } catch (Exception ex) {
            log.error("Import job {} failed",reservation.jobId(),ex);
            String message = ex instanceof IOException
                    ? "Archive unreadable or outside import limits"
                    : "Database or validation failure; check the service logs";
            fail(reservation,"IMPORT_FAILED",message);
        } finally {
            deleteFile(archive);
        }
    }

    private void fail(Reservation reservation, String code, String message) {
        transaction.executeWithoutResult(status -> {
            // Do not turn a successfully committed snapshot into a failure.
            int updated = jdbc.update("""
                UPDATE import_job SET status='FAILED',error_code=?,error_message=?,finished_at=now()
                WHERE id=? AND status IN ('QUEUED','RUNNING')
                """,code,message,reservation.jobId());
            if (updated > 0) {
                jdbc.update("UPDATE dataset_version SET status='FAILED' WHERE id=? AND status='STAGING'",
                        reservation.datasetId());
            }
        });
    }

    // Recovery for ONE local service instance. No distributed worker lease yet.
    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedImports() {
        transaction.executeWithoutResult(status -> {
            jdbc.update("""
                UPDATE import_job SET status='FAILED',error_code='INTERRUPTED',
                       error_message='Service restarted; submit the same ZIP again',finished_at=now()
                WHERE status IN ('QUEUED','RUNNING')
                """);
            jdbc.update("UPDATE dataset_version SET status='FAILED' WHERE status='STAGING'");
        });
    }

    public ImportStatus getStatus(UUID jobId) {
        List<ImportStatus> results = jdbc.query(STATUS_SELECT + " WHERE j.id=?",
                (rs,row) -> mapStatus(rs),jobId);
        if (results.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Import not found");
        return results.getFirst();
    }

    public List<DatasetSummary> datasets(UUID areaId) {
        return jdbc.query("""
            SELECT id,area_id,status,row_count,valid_count,pixel_count,from_year,to_year,sha256
            FROM dataset_version WHERE area_id=? AND status='READY'
            ORDER BY ready_at DESC LIMIT 100
            """, (rs,row) -> new DatasetSummary(rs.getObject("id", UUID.class),
                rs.getObject("area_id",UUID.class),rs.getString("status"),
                rs.getLong("row_count"),rs.getLong("valid_count"),rs.getLong("pixel_count"),
                rs.getObject("from_year",Integer.class),rs.getObject("to_year",Integer.class),
                rs.getString("sha256")),areaId);
    }

    public List<DatasetSummary> datasetsForAreas(java.util.Collection<UUID> areaIds) {
        if (areaIds == null || areaIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(areaIds.size(), "?"));
        String sql = """
            SELECT id,area_id,status,row_count,valid_count,pixel_count,from_year,to_year,sha256
            FROM dataset_version
            WHERE area_id IN (""" + placeholders + """
            ) AND status='READY'
            ORDER BY ready_at DESC LIMIT 100
            """;
        return jdbc.query(sql, (rs, row) -> new DatasetSummary(
                rs.getObject("id", UUID.class),
                rs.getObject("area_id", UUID.class),
                rs.getString("status"),
                rs.getLong("row_count"),
                rs.getLong("valid_count"),
                rs.getLong("pixel_count"),
                rs.getObject("from_year", Integer.class),
                rs.getObject("to_year", Integer.class),
                rs.getString("sha256")
        ), areaIds.toArray());
    }

    private ImportStatus mapStatus(ResultSet rs) throws SQLException {
        return new ImportStatus(rs.getObject("id",UUID.class),
                rs.getObject("dataset_id",UUID.class),rs.getObject("area_id",UUID.class),
                rs.getString("status"),rs.getString("dataset_status"),
                rs.getLong("row_count"),rs.getLong("valid_count"),rs.getLong("pixel_count"),
                rs.getObject("from_year",Integer.class),rs.getObject("to_year",Integer.class),
                rs.getString("error_code"),rs.getString("error_message"));
    }

    private void deleteFile(Path archive) {
        try { Files.deleteIfExists(archive); }
        catch (IOException e) { log.warn("Temporary ZIP cleanup failed",e); }
    }
}
