package com.aiinterview.v2.interview.dto;

import java.util.List;
import java.util.Map;

public record InterviewDetailView(InterviewView interview, List<UtteranceView> utterances, List<AnswerView> answers,
                                  List<Map<String, Object>> sources) {
}
