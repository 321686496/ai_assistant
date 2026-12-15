package com.aiinterview.v2.career.storage;

import com.aiinterview.v2.common.error.BusinessException;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;

/**
 * 简历文件对象存储封装：所有失败统一翻译为 503 STORAGE_UNAVAILABLE（或删除仅记日志）。
 * 对象键约定 resumes/{userId}/{resumeId}/{filename}。
 */
@Component
public class MinioFileStorage {

    private static final Logger log = LoggerFactory.getLogger(MinioFileStorage.class);

    private final MinioClient client;
    private final String bucket;

    public MinioFileStorage(MinioClient client, @Value("${ai.storage.minio.bucket}") String bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    public void upload(String path, byte[] content, String contentType) {
        try (var in = new ByteArrayInputStream(content)) {
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket).object(path)
                    .contentType(contentType == null ? "application/octet-stream" : contentType)
                    .stream(in, content.length, -1)
                    .build());
        } catch (Exception e) {
            log.warn("MinIO 上传失败 path={}: {}", path, e.getMessage());
            throw new BusinessException(503, "STORAGE_UNAVAILABLE", "文件存储暂不可用，请稍后重试");
        }
    }

    public byte[] download(String path) {
        try (var stream = client.getObject(GetObjectArgs.builder().bucket(bucket).object(path).build())) {
            return stream.readAllBytes();
        } catch (Exception e) {
            log.warn("MinIO 下载失败 path={}: {}", path, e.getMessage());
            throw new BusinessException(503, "STORAGE_UNAVAILABLE", "文件存储暂不可用，请稍后重试");
        }
    }

    public void delete(String path) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(path).build());
        } catch (Exception e) {
            log.warn("MinIO 删除失败 path={}: {}", path, e.getMessage());
        }
    }
}
