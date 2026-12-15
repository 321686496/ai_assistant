package com.aiinterview.v2.interview.dto;

import com.aiinterview.v2.interview.entity.Interview;

import java.time.Instant;

public record InterviewView(String id, String title, String status, String scenarioId, Instant startedAt,
                            Instant endedAt, double durationSec, long audioBytes, int minutesBilled,
                            Instant createdAt, long utteranceCount, boolean hasReport,
                            String applicationId, String roundId) {

    public static InterviewView of(Interview interview, long utteranceCount, boolean hasReport) {
        return new InterviewView(interview.getId(), interview.getTitle(), interview.getStatus(),
                interview.getScenarioId(), interview.getStartedAt(), interview.getEndedAt(),
                interview.getDurationSec(), interview.getAudioBytes(), interview.getMinutesBilled(),
                interview.getCreatedAt(), utteranceCount, hasReport,
                interview.getApplicationId(), interview.getRoundId());
    }
}
