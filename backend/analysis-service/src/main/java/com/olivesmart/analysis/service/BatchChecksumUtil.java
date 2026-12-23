package com.olivesmart.analysis.service;

import com.olivesmart.analysis.dto.DetectorScoreDto;
import com.olivesmart.analysis.dto.PredictorValueDto;
import com.olivesmart.analysis.dto.SubmitBatchRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic SHA-256 checksum utilities for idempotency request hashing
 * and worker result-batch integrity verification.
 */
public final class BatchChecksumUtil {

    private BatchChecksumUtil() {}

    public static LocalDate expectedWeekStart(int year, int week) {
        return LocalDate.of(year, 1, 1).plusDays(7L * (week - 1));
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    /**
     * Computes a deterministic SHA-256 checksum over a result batch.
     * Records are ordered by (pixelId, year, week); scores by modelId; predictions by predictorId.
     */
    public static String computeBatchChecksum(List<SubmitBatchRequest.PixelWeekBatchItem> records) {
        StringBuilder sb = new StringBuilder();
        List<SubmitBatchRequest.PixelWeekBatchItem> sorted = records.stream()
                .sorted(Comparator
                        .comparing((SubmitBatchRequest.PixelWeekBatchItem r) -> r.pixelId().toString())
                        .thenComparingInt(SubmitBatchRequest.PixelWeekBatchItem::year)
                        .thenComparingInt(SubmitBatchRequest.PixelWeekBatchItem::week))
                .toList();

        for (SubmitBatchRequest.PixelWeekBatchItem r : sorted) {
            LocalDate ws = r.weekStart() != null ? r.weekStart() : expectedWeekStart(r.year(), r.week());
            sb.append(r.pixelId()).append('|')
                    .append(r.year()).append('|')
                    .append(r.week()).append('|')
                    .append(ws).append('|')
                    .append(fmtDouble(r.longitude())).append('|')
                    .append(fmtDouble(r.latitude())).append('|')
                    .append(r.evaluable()).append('|')
                    .append(fmtStr(r.abstentionReason())).append('|')
                    .append(r.consensus() == null ? "null" : r.consensus()).append('|')
                    .append(fmtStr(r.priority())).append('|');

            sb.append("S[");
            if (r.scores() != null) {
                List<DetectorScoreDto> sortedScores = r.scores().stream()
                        .sorted(Comparator.comparing(s -> s.modelId() == null ? "" : s.modelId()))
                        .toList();
                for (int i = 0; i < sortedScores.size(); i++) {
                    if (i > 0) sb.append(',');
                    DetectorScoreDto s = sortedScores.get(i);
                    sb.append(fmtStr(s.modelId())).append(':')
                            .append(fmtDouble(s.score())).append(':')
                            .append(fmtDouble(s.threshold())).append(':')
                            .append(s.flagged() == null ? "null" : s.flagged());
                }
            }
            sb.append("]|P[");
            if (r.predictions() != null) {
                List<PredictorValueDto> sortedPreds = r.predictions().stream()
                        .sorted(Comparator.comparing(p -> p.predictorId() == null ? "" : p.predictorId()))
                        .toList();
                for (int i = 0; i < sortedPreds.size(); i++) {
                    if (i > 0) sb.append(',');
                    PredictorValueDto p = sortedPreds.get(i);
                    sb.append(fmtStr(p.predictorId())).append(':')
                            .append(fmtDouble(p.ndviPredicted())).append(':')
                            .append(fmtDouble(p.ndviObserved()));
                }
            }
            sb.append("]\n");
        }
        return sha256Hex(sb.toString());
    }

    private static String fmtDouble(Double v) {
        if (v == null) return "null";
        return String.format(Locale.ROOT, "%.6f", v);
    }

    private static String fmtStr(String s) {
        return s == null ? "null" : s;
    }
}
