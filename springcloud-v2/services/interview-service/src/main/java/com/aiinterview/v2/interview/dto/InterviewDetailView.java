package com.aiinterview.v2.interview.dto;

import java.util.List;

public record InterviewDetailView(InterviewView interview, List<UtteranceView> utterances, List<AnswerView> answers) {
}
