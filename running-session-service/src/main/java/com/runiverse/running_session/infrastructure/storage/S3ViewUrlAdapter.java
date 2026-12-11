package com.runiverse.running_session.infrastructure.storage;

import com.runiverse.running_session.application.running.port.out.GenerateViewUrlPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

// 메인 S3StorageAdapter.generate(key)와 같은 버킷 · 수명이다 — 앱은 어느 서버가 서명했는지 모른다
@Component
@RequiredArgsConstructor
public class S3ViewUrlAdapter implements GenerateViewUrlPort {

    private final S3Presigner s3Presigner;
    private final S3Properties properties;

    @Override
    public String generate(String key) {
        GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                .bucket(properties.userAssetBucket())
                .key(key)
                .build();
        PresignedGetObjectRequest presigned = s3Presigner.presignGetObject(builder -> builder
                .signatureDuration(properties.viewUrlTtl())
                .getObjectRequest(getObjectRequest));
        return presigned.url().toString();
    }
}
