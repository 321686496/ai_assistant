package com.aiinterview.v2.interview.dto;

import com.aiinterview.v2.interview.entity.Utterance;

public record UtteranceView(String id, int seq, String speaker, String text, int startMs, int endMs) {

    public static UtteranceView of(Utterance utterance) {
        return new UtteranceView(utterance.getId(), utterance.getSeq(), utterance.getSpeaker(),
                utterance.getText(), utterance.getStartMs(), utterance.getEndMs());
    }
}
