package com.aiinterview.v2.interview.service;

import com.aiinterview.v2.common.error.BusinessException;
import com.aiinterview.v2.interview.entity.Interview;
import com.aiinterview.v2.interview.repository.AnswerRepository;
import com.aiinterview.v2.interview.repository.InterviewRepository;
import com.aiinterview.v2.interview.repository.UtteranceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** ws start 复用判定：interviewId 命中本人 LIVE 面试才复用，否则报错；不传走新建路径。 */
class InterviewStartReuseTest {

    private final InterviewRepository interviews = mock(InterviewRepository.class);
    private final InterviewService service = new InterviewService(interviews,
            mock(UtteranceRepository.class), mock(AnswerRepository.class),
            mock(QuotaGateway.class), mock(ReportGateway.class), new ObjectMapper(), "./data/audio");

    private Interview live(String id, String userId) {
        return Interview.start(id, userId, "模拟面试", "s-1", "app-1", "round-1");
    }

    @Test
    void 未传interviewId返回null走新建路径() {
        assertThat(service.resolveStartReuse("u-1", null)).isNull();
        assertThat(service.resolveStartReuse("u-1", "   ")).isNull();
    }

    @Test
    void 命中本人LIVE面试返回该行() {
        Interview existing = live("i-1", "u-1");
        when(interviews.findById("i-1")).thenReturn(Optional.of(existing));
        assertThat(service.resolveStartReuse("u-1", " i-1 ")).isSameAs(existing);
    }

    @Test
    void 不存在或非本人抛404() {
        when(interviews.findById("missing")).thenReturn(Optional.empty());
        when(interviews.findById("i-2")).thenReturn(Optional.of(live("i-2", "u-9")));

        assertThatThrownBy(() -> service.resolveStartReuse("u-1", "missing"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(404);
                    assertThat(e.getCode()).isEqualTo("INTERVIEW_NOT_REUSABLE");
                });
        assertThatThrownBy(() -> service.resolveStartReuse("u-1", "i-2"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(404));
    }

    @Test
    void 已结束面试不可复用() {
        Interview finished = live("i-3", "u-1");
        finished.finish("FINISHED", Instant.now(), 120, 1024);
        when(interviews.findById("i-3")).thenReturn(Optional.of(finished));

        assertThatThrownBy(() -> service.resolveStartReuse("u-1", "i-3"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INTERVIEW_NOT_REUSABLE"));
    }
}
