package com.aiinterview.v2.ai.assistant;

import com.aiinterview.v2.ai.assistant.AgentToolRegistry.CustomToolConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 自定义 HTTP/Webhook 工具执行器：把模型给出的参数填入 URL / 请求体模板，
 * 代理请求后台配置的目标服务，并将响应截断后回填模型。异常一律转失败文本，会话不中断。
 */
@Component
public class CustomToolExecutor {

    private static final Logger log = LoggerFactory.getLogger(CustomToolExecutor.class);
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z0-9_]+)\\}");
    private static final int MAX_RESPONSE_CHARS = 2000;
    private static final int MAX_SUMMARY_CHARS = 200;

    private final ObjectMapper mapper;

    public CustomToolExecutor(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public AssistantTools.ToolOutcome execute(CustomToolConfig config, String userId, String sessionId,
                                              JsonNode arguments) {
        long start = System.currentTimeMillis();
        try {
            JsonNode args = arguments == null || arguments.isObject() ? arguments : mapper.createObjectNode();
            String url = renderUrl(config.url(), args);
            String body = renderBody(config, args);
            HttpMethod method = HttpMethod.valueOf(config.httpMethod());
            RestClient.ResponseSpec spec = body == null
                    ? client(config.timeoutMs()).method(method).uri(url)
                            .headers(headers -> applyHeaders(headers, config, userId, sessionId))
                            .retrieve()
                    : client(config.timeoutMs()).method(method).uri(url)
                            .headers(headers -> applyHeaders(headers, config, userId, sessionId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(body)
                            .retrieve();
            // 按 UTF-8 解码响应避免中文乱码；4xx/5xx 由下方 HttpStatusCodeException 捕获转为失败文本
            ResponseEntity<byte[]> response = spec.toEntity(byte[].class);
            String text = response.getBody() == null ? ""
                    : new String(response.getBody(), StandardCharsets.UTF_8);
            int status = response.getStatusCode().value();
            if (!response.getStatusCode().is2xxSuccessful()) {
                return failed("工具执行失败（HTTP " + status + "）：" + truncate(text, 300));
            }
            String modelResult = truncate(text, MAX_RESPONSE_CHARS);
            String summary = "自定义工具 " + config.name() + " 调用成功（HTTP " + status + "，"
                    + (System.currentTimeMillis() - start) + "ms）";
            return new AssistantTools.ToolOutcome(true, modelResult, truncate(summary, MAX_SUMMARY_CHARS),
                    null, null);
        } catch (HttpStatusCodeException e) {
            return failed("工具执行失败（HTTP " + e.getStatusCode().value() + "）："
                    + truncate(e.getResponseBodyAsString(StandardCharsets.UTF_8), 300));
        } catch (Exception e) {
            log.warn("自定义智能体工具执行失败 name={} userId={}: {}", config.name(), userId, e.getMessage());
            return failed("工具执行失败：" + e.getMessage());
        }
    }

    /** 后台「测试调用」：用空参数发一次最小请求，返回状态码与耗时供管理员核对配置。 */
    public TestOutcome test(CustomToolConfig config) {
        long start = System.currentTimeMillis();
        try {
            String url = renderUrl(config.url(), mapper.createObjectNode());
            String body = renderBody(config, mapper.createObjectNode());
            HttpMethod method = HttpMethod.valueOf(config.httpMethod());
            RestClient.ResponseSpec spec = body == null
                    ? client(config.timeoutMs()).method(method).uri(url)
                            .headers(headers -> applyHeaders(headers, config, null, null))
                            .retrieve()
                    : client(config.timeoutMs()).method(method).uri(url)
                            .headers(headers -> applyHeaders(headers, config, null, null))
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(body)
                            .retrieve();
            ResponseEntity<byte[]> response = spec.toEntity(byte[].class);
            String text = response.getBody() == null ? ""
                    : new String(response.getBody(), StandardCharsets.UTF_8);
            return new TestOutcome(response.getStatusCode().is2xxSuccessful(),
                    response.getStatusCode().value(), System.currentTimeMillis() - start,
                    response.getStatusCode().is2xxSuccessful() ? "" : truncate(text, 300));
        } catch (HttpStatusCodeException e) {
            return new TestOutcome(false, e.getStatusCode().value(), System.currentTimeMillis() - start,
                    truncate(e.getResponseBodyAsString(StandardCharsets.UTF_8), 300));
        } catch (Exception e) {
            return new TestOutcome(false, 0, System.currentTimeMillis() - start, e.getMessage());
        }
    }

    public record TestOutcome(boolean ok, int status, long latencyMs, String error) {
    }

    private void applyHeaders(HttpHeaders headers, CustomToolConfig config, String userId, String sessionId) {
        if (config.headers() != null) {
            config.headers().forEach((key, value) -> {
                if (key != null && !key.equalsIgnoreCase("Content-Type")) {
                    headers.set(key, value);
                }
            });
        }
        if (userId != null && !userId.isBlank()) headers.set("X-AI-User-Id", userId);
        if (sessionId != null && !sessionId.isBlank()) headers.set("X-AI-Session-Id", sessionId);
    }

    private RestClient client(int timeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Math.min(timeoutMs, 10_000));
        factory.setReadTimeout(timeoutMs);
        return RestClient.builder().requestFactory(factory).build();
    }

    private String renderUrl(String template, JsonNode args) {
        return replace(template, args, true);
    }

    private String renderBody(CustomToolConfig config, JsonNode args) {
        if (config.bodyTemplate() != null && !config.bodyTemplate().isBlank()) {
            String rendered = replace(config.bodyTemplate(), args, false);
            try {
                JsonNode parsed = mapper.readTree(rendered);
                // 占位符替换后仍须是合法 JSON，避免模型参数注入破坏结构
                return parsed == null || !parsed.isObject() ? rendered : parsed.toString();
            } catch (Exception e) {
                throw new IllegalStateException("请求体模板渲染后不是合法 JSON：" + rendered, e);
            }
        }
        if ("GET".equals(config.httpMethod()) || "DELETE".equals(config.httpMethod())) {
            return null;
        }
        return args == null ? "{}" : args.toString();
    }

    private String replace(String template, JsonNode args, boolean urlEncode) {
        Matcher matcher = PLACEHOLDER.matcher(template == null ? "" : template);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String key = matcher.group(1);
            JsonNode value = args == null ? null : args.get(key);
            String replacement;
            if (value == null || value.isNull() || value.isMissingNode()) {
                replacement = urlEncode ? "" : "null";
            } else if (value.isTextual()) {
                String text = value.asText();
                replacement = urlEncode ? URLEncoder.encode(text, StandardCharsets.UTF_8)
                        : jsonStringContent(text);
            } else {
                replacement = urlEncode ? URLEncoder.encode(value.asText(), StandardCharsets.UTF_8)
                        : value.toString();
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** 模板占位符位于 JSON 字符串字面量内，只需转义字符串内容（不重复包裹引号）。 */
    private String jsonStringContent(String text) {
        String quoted = mapper.valueToTree(text).toString();
        return quoted.substring(1, quoted.length() - 1);
    }

    private AssistantTools.ToolOutcome failed(String message) {
        return new AssistantTools.ToolOutcome(false, message, message, null, null);
    }

    private static String truncate(String value, int maxChars) {
        String text = value == null ? "" : value;
        return text.length() <= maxChars ? text : text.substring(0, maxChars);
    }
}
