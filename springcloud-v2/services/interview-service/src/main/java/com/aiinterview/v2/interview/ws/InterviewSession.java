package com.aiinterview.v2.interview.ws;

import com.aiinterview.v2.interview.entity.Utterance;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一场进行中的面试会话（单实例内存态，断线可重连）。
 */
public class InterviewSession {

    private static final int RECENT_KEEP = 64;

    private final String interviewId;
    private final String userId;
    private final WavWriter wav;
    private final AtomicInteger sequence = new AtomicInteger();
    private final AtomicBoolean ended = new AtomicBoolean(false);
    private final Deque<Utterance> recent = new ArrayDeque<>();
    private final long startedAtNanos = System.nanoTime();

    private volatile WebSocketSession socket;
    private volatile boolean paused;
    private volatile List<Map<String, Object>> questions = List.of();
    private volatile int scenarioIndex;
    private volatile ScheduledFuture<?> keepalive;
    private volatile ScheduledFuture<?> coachTask;
    private volatile String applicationId;
    private final ByteArrayOutputStream asrBuffer = new ByteArrayOutputStream();
    private long asrOffsetBytes;

    public InterviewSession(String interviewId, String userId, WavWriter wav) {
        this.interviewId = interviewId;
        this.userId = userId;
        this.wav = wav;
    }

    public String interviewId() {
        return interviewId;
    }

    public String userId() {
        return userId;
    }

    public WavWriter wav() {
        return wav;
    }

    public int nextSeq() {
        return sequence.incrementAndGet();
    }

    public int currentSeq() {
        return sequence.get();
    }

    public boolean paused() {
        return paused;
    }

    public void pause() {
        this.paused = true;
    }

    public void resume() {
        this.paused = false;
    }

    public boolean ended() {
        return ended.get();
    }

    /**
     * 返回 true 表示本次调用完成了“从未结束到已结束”的状态切换。
     */
    public boolean markEnded() {
        return ended.compareAndSet(false, true);
    }

    public long elapsedMs() {
        return (System.nanoTime() - startedAtNanos) / 1_000_000L;
    }

    public void bind(WebSocketSession session) {
        this.socket = session;
    }

    public WebSocketSession socket() {
        return socket;
    }

    public void addRecent(Utterance utterance) {
        synchronized (recent) {
            recent.addLast(utterance);
            while (recent.size() > RECENT_KEEP) {
                recent.removeFirst();
            }
        }
    }

    public List<Utterance> recentUtterances(int limit) {
        synchronized (recent) {
            int skip = Math.max(0, recent.size() - limit);
            return recent.stream().skip(skip).toList();
        }
    }

    public void questions(List<Map<String, Object>> questions) {
        this.questions = questions == null ? List.of() : List.copyOf(questions);
    }

    public List<Map<String, Object>> questions() {
        return questions;
    }

    public int scenarioIndex() {
        return scenarioIndex;
    }

    public void scenarioIndex(int index) {
        this.scenarioIndex = index;
    }

    public void keepalive(ScheduledFuture<?> future) {
        cancelKeepalive();
        this.keepalive = future;
    }

    public void cancelKeepalive() {
        ScheduledFuture<?> current = keepalive;
        if (current != null) {
            current.cancel(false);
            keepalive = null;
        }
    }

    public void coachTask(ScheduledFuture<?> future) {
        ScheduledFuture<?> previous = coachTask;
        if (previous != null) {
            previous.cancel(false);
        }
        this.coachTask = future;
    }

    public void cancelCoach() {
        ScheduledFuture<?> previous = coachTask;
        if (previous != null) {
            previous.cancel(false);
            coachTask = null;
        }
    }

    /** 关联的求职申请（可空，null=未关联，行为与旧版一致）。 */
    public void applicationId(String value) {
        this.applicationId = value;
    }

    public String applicationId() {
        return applicationId;
    }

    /**
     * 收集音频到切片缓冲区；达到阈值时返回一个切片及其时间范围。
     */
    public synchronized AsrChunk takeAsrChunk(int chunkBytes) {
        if (asrBuffer.size() < chunkBytes) {
            return null;
        }
        byte[] all = asrBuffer.toByteArray();
        byte[] chunk = java.util.Arrays.copyOfRange(all, 0, chunkBytes);
        byte[] rest = java.util.Arrays.copyOfRange(all, chunkBytes, all.length);
        asrBuffer.reset();
        asrBuffer.writeBytes(rest);
        int startMs = milliseconds(asrOffsetBytes);
        asrOffsetBytes += chunkBytes;
        return new AsrChunk(chunk, startMs, milliseconds(asrOffsetBytes));
    }

    /**
     * 收尾时取出剩余音频。
     */
    public synchronized AsrChunk drainAsr() {
        if (asrBuffer.size() == 0) {
            return null;
        }
        byte[] rest = asrBuffer.toByteArray();
        asrBuffer.reset();
        int startMs = milliseconds(asrOffsetBytes);
        asrOffsetBytes += rest.length;
        return new AsrChunk(rest, startMs, milliseconds(asrOffsetBytes));
    }

    private int milliseconds(long bytes) {
        return (int) (bytes * 1000L / (WavWriter.SAMPLE_RATE * 2L));
    }

    public record AsrChunk(byte[] pcm, int startMs, int endMs) {
    }

    public void send(String type, Map<String, Object> payload) {        WebSocketSession session = socket;
        if (session == null || !session.isOpen()) {
            return;
        }
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", type);
        event.put("session_id", interviewId);
        if (payload != null) {
            event.putAll(payload);
        }
        try {
            session.sendMessage(new TextMessage(EventJson.write(event)));
        } catch (IOException ignored) {
            // 发送失败按断线处理，等待重连或 keepalive 超时
        }
    }
}
