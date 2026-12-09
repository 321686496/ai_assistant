package com.aiinterview.v2.interview.ws;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * 单实例会话表。多实例部署时应结合粘性路由或分布式会话（见 README 的分布式说明）。
 */
@Component
public class SessionManager {

    private final Map<String, InterviewSession> sessions = new ConcurrentHashMap<>();

    public InterviewSession get(String interviewId) {
        return sessions.get(interviewId);
    }

    /**
     * 放入新会话；同一面试被重复 start 时，旧会话交给回调收尾。
     */
    public void put(InterviewSession session, BiConsumer<InterviewSession, String> onReplaced) {
        InterviewSession previous = sessions.put(session.interviewId(), session);
        if (previous != null && previous != session && onReplaced != null) {
            onReplaced.accept(previous, "replaced");
        }
    }

    public void remove(String interviewId) {
        sessions.remove(interviewId);
    }
}
