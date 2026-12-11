package com.lumem.hgest.storage;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.time.Duration;
import java.util.stream.Stream;

@Component
public class PhotoStorage {

    private static final Logger log = LoggerFactory.getLogger(PhotoStorage.class);

    private final S3Client client;
    private final S3Presigner presigner;
    private final String bucket;

    public PhotoStorage(
            @Value("${hgest.r2.endpoint:}") String endpoint,
            @Value("${hgest.r2.access-key-id:}") String accessKeyId,
            @Value("${hgest.r2.secret-access-key:}") String secretAccessKey,
            @Value("${hgest.r2.bucket:}") String bucket
    ) {
        this.bucket = bucket;

        if (Stream.of(endpoint, accessKeyId, secretAccessKey, bucket).anyMatch(String::isBlank)) {
            log.warn("hgest.r2.* is not fully set: shift photos are disabled");
            this.client = null;
            this.presigner = null;
            return;
        }

        URI endpointUri = URI.create(endpoint.trim().replaceAll("/+$", ""));
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(accessKeyId.trim(), secretAccessKey.trim()));

        this.client = S3Client.builder()
                .endpointOverride(endpointUri)
                .region(Region.of("auto"))
                .credentialsProvider(credentials)
                .forcePathStyle(true)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .build();

        this.presigner = S3Presigner.builder()
                .endpointOverride(endpointUri)
                .region(Region.of("auto"))
                .credentialsProvider(credentials)
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    public boolean isConfigured() {
        return client != null;
    }

    public void put(String key, String contentType, InputStream content, long size) {
        client.putObject(
                PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType(contentType)
                        .contentLength(size)
                        .build(),
                RequestBody.fromInputStream(content, size));
    }

    public void deleteQuietly(String key) {
        if (key == null || client == null) return;
        try {
            client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (RuntimeException e) {
            log.warn("could not delete stored photo {}", key, e);
        }
    }

    public URL presignedGetUrl(String key, Duration validFor) {
        return presigner.presignGetObject(GetObjectPresignRequest.builder()
                        .signatureDuration(validFor)
                        .getObjectRequest(get -> get.bucket(bucket).key(key))
                        .build())
                .url();
    }

    @PreDestroy
    void close() {
        if (client != null) client.close();
        if (presigner != null) presigner.close();
    }
}
