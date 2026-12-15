package com.aiinterview.v2.common.feign.client;

import com.aiinterview.v2.common.api.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * knowledge-service 文本抽取契约：career-service 异步解析简历时复用文档解析能力
 * （txt/md/pdf/docx → 纯文本），文件字节以 base64 传输避免 multipart 组装。
 */
@FeignClient(name = "knowledge-service", path = "/internal/knowledge")
public interface KnowledgeExtractClient {

    @PostMapping("/extract")
    ApiResponse<ExtractPayload> extract(@RequestBody ExtractCommand command);

    /** filename 用于识别扩展名；contentBase64 为文件字节流的 base64 编码。 */
    record ExtractCommand(String filename, String contentBase64) {
    }

    /** fileType 为小写扩展名；text 为抽取出的纯文本。 */
    record ExtractPayload(String fileType, String text) {
    }
}
