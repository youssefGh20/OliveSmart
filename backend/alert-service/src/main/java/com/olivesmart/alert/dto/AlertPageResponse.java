package com.olivesmart.alert.dto;

import java.util.List;

public record AlertPageResponse(
        List<AlertSummaryDto> items,
        int count,
        String nextCursor
) {}
