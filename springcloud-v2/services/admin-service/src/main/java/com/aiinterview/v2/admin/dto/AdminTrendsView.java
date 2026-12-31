package com.aiinterview.v2.admin.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Each series is aligned to dates; a missing series means its source is unavailable. */
public record AdminTrendsView(List<LocalDate> dates, Map<String, List<Long>> series) {
}
