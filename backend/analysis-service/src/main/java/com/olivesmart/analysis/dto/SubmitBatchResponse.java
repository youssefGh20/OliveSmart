package com.olivesmart.analysis.dto;

import java.util.UUID;

public record SubmitBatchResponse(
        UUID runId,
        UUID attemptId,
        String batchId,
        String checksum,
        int recordCount,
        boolean duplicate
) {}
