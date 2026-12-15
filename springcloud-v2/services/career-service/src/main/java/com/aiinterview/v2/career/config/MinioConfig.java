package com.aiinterview.v2.career.config;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MinIO 客户端与 bucket 初始化：bucket 缺失时自动创建（首版不做策略配置）。
 */
@Configuration
public class MinioConfig {

    private static final Logger log = LoggerFactory.getLogger(MinioConfig.class);

    @Bean
    public MinioClient minioClient(@Value("${ai.storage.minio.endpoint}") String endpoint,
                                   @Value("${ai.storage.minio.access-key}") String accessKey,
                                   @Value("${ai.storage.minio.secret-key}") String secretKey) {
        return MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).build();
    }

    @Bean
    public String careerBucket(MinioClient client,
                               @Value("${ai.storage.minio.bucket}") String bucket) {
        try {
            boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            }
        } catch (Exception e) {
            log.warn("MinIO bucket 初始化失败（启动继续，上传时会再次报错）: {}", e.getMessage());
        }
        return bucket;
    }
}
