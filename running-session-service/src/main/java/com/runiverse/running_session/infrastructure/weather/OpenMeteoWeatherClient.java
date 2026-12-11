package com.runiverse.running_session.infrastructure.weather;

import com.runiverse.running_session.application.running.port.out.Weather;
import com.runiverse.running_session.infrastructure.weather.dto.OpenMeteoResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

@Slf4j
@Component
public class OpenMeteoWeatherClient {

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:00");
    private final RestClient restClient;

    // 메인은 Boot의 RestClient.Builder로 만들지만 세션에는 그 스타터가 없다 — spring-web만으로 같은 클라이언트를 만든다.
    // 메인도 클래스패스 탐지로 JDK 클라이언트를 고르므로 시간 제한은 같다: 연결과, 요청 전체에 걸리는 읽기 제한
    OpenMeteoWeatherClient(WeatherProperties properties) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .build());
        requestFactory.setReadTimeout(properties.timeout());
        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUri())
                .requestFactory(requestFactory)
                .build();
    }

    // 통신 실패는 예외로 던지고 값 없음은 Optional.empty로 구분한다 —
    // 앞은 재시도할 값어치가 있고 뒤는 다시 물어도 같은 답이다
    Optional<Weather> fetch(double latitude, double longitude, LocalDateTime at) {
        // 저장 시각과 조회 시각의 기준을 하나로 묶는다 —
        // DefaultTimeZoneInitializer가 JVM 기본 존을 app.time-zone으로 고정해둔다
        ZoneId zone = ZoneId.systemDefault();
        OpenMeteoResponse response = restClient.get()
                .uri(uri -> uri.path("/v1/forecast")
                        .queryParam("latitude", latitude)
                        .queryParam("longitude", longitude)
                        .queryParam("hourly", "weather_code,temperature_2m")
                        .queryParam("timezone", zone.getId())
                        // 한 시각만 집어 온다. past_days는 이 둘과 함께 쓸 수 없고,
                        // 지난 시각도 이 파라미터만으로 조회된다
                        .queryParam("start_hour", at.format(HOUR))
                        .queryParam("end_hour", at.format(HOUR))
                        .build())
                .retrieve()
                .body(OpenMeteoResponse.class);
        return toWeather(response);
    }

    private Optional<Weather> toWeather(OpenMeteoResponse response) {
        if (response == null || response.hourly() == null) {
            log.warn("[러닝] 날씨 조회 실패: 응답 비어 있음");
            return Optional.empty();
        }
        Integer code = first(response.hourly().weatherCode());
        BigDecimal temperature = first(response.hourly().temperature());
        // 반쪽 값을 기록에 넣느니 폴백 기본값이 낫다 — 두 값은 함께 판정에 쓰인다
        if (code == null || temperature == null) {
            log.warn("[러닝] 날씨 조회 실패: 날씨 값 누락 - hasCode={}, hasTemperature={}",
                    code != null, temperature != null);
            return Optional.empty();
        }
        return Optional.of(new Weather(code, temperature));
    }

    private <T> T first(List<T> values) {
        return values == null || values.isEmpty() ? null : values.get(0);
    }
}
