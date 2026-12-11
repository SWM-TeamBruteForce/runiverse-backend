package com.runiverse.running_session.infrastructure.storage;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.time.Duration;

// 서명은 로컬 계산이라 S3를 부르지 않는다. 올리기 클라이언트는 끝내기의 원본 트랙 업로드가 쓴다
@Configuration
public class S3ClientConfig {

    @Bean
    public S3Presigner s3Presigner(S3Properties properties) {
        return S3Presigner.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(credentialsProvider(properties))
                .build();
    }

    // 시도마다 3초 — 메인과 같다. 업로드 한 건 전체의 상한은 어댑터가 요청에 건다(GpsTrackS3Adapter)
    @Bean
    public S3Client s3Client(S3Properties properties) {
        return S3Client.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(credentialsProvider(properties))
                .overrideConfiguration(c -> c.apiCallAttemptTimeout(Duration.ofSeconds(3)))
                .build();
    }

    // test · 운영 서버는 IAM 역할에 권한이 있어 키가 필요 없다(메인과 같다)
    private static AwsCredentialsProvider credentialsProvider(S3Properties properties) {
        if (StringUtils.hasText(properties.accessKeyId()) && StringUtils.hasText(properties.secretAccessKey())) {
            return StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(properties.accessKeyId(), properties.secretAccessKey()));
        }
        return DefaultCredentialsProvider.builder().build();
    }
}
