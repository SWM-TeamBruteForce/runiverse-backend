package com.runiverse.running_session.unit_test.infrastructure.storage;

import com.runiverse.running_session.infrastructure.storage.S3ClientConfig;
import com.runiverse.running_session.infrastructure.storage.S3Properties;
import com.runiverse.running_session.infrastructure.storage.S3ViewUrlAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

// 서명은 로컬 계산이라 진짜 서명기로 주소 모양을 본다 — 네트워크를 쓰지 않는다
@DisplayName("S3 보기 주소 서명 어댑터 단위 테스트")
class S3ViewUrlAdapterTest {

    private static final String KEY = "profiles/01a1e874-91e8-73b4-9680-d7f377cbd009/photo.jpg";
    private static final S3Properties PROPERTIES = new S3Properties(
            "ap-northeast-2", "s3-runiverse-user-assets-local", "s3-runiverse-gps-tracks-local",
            Duration.ofHours(1), "test-access", "test-secret");

    private final S3Presigner presigner = new S3ClientConfig().s3Presigner(PROPERTIES);
    private final S3ViewUrlAdapter adapter = new S3ViewUrlAdapter(presigner, PROPERTIES);

    @AfterEach
    void tearDown() {
        presigner.close();
    }

    @Test
    @DisplayName("사용자 자산 버킷의 그 key를 1시간짜리 GET 서명 주소로 만든다")
    void signsUserAssetObjectForOneHour() {
        // when
        URI url = URI.create(adapter.generate(KEY));

        // then -> 메인과 같은 버킷 · 수명이다(D-97)
        assertThat(url.getHost()).startsWith("s3-runiverse-user-assets-local.");
        assertThat(url.getPath()).isEqualTo("/" + KEY);
        assertThat(url.getQuery())
                .contains("X-Amz-Expires=3600")
                .contains("X-Amz-Signature=");
    }
}
