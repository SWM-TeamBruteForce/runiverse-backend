package com.runiverse.running_service.support;

import com.runiverse.running_service.application.running.port.out.RoutePoint;

import java.util.List;

// 테스트 경로 픽스처를 만든다 — 앱은 세션이 인코딩한 문자열을 받아 디코드만 한다(PolylineDecoder)
public final class PolylineEncoder {

    private static final double FACTOR = 1e5;        // 정밀도 5
    private static final int CHUNK_MASK = 0x1f;      // 한 번에 떼는 5비트
    private static final int CONTINUATION = 0x20;    // "뒤에 더 있다" 표시
    private static final int ASCII_OFFSET = 63;

    private PolylineEncoder() {
    }

    public static String encode(List<RoutePoint> points) {
        return encodePoints(points);
    }

    public static String encodePoints(List<RoutePoint> points) {
        StringBuilder encoded = new StringBuilder();
        long previousLatitude = 0;
        long previousLongitude = 0;
        for (RoutePoint point : points) {
            // 먼저 반올림하고 그다음 차분을 낸다 — 순서가 바뀌면 점마다 오차가 쌓인다
            long latitude = Math.round(point.latitude() * FACTOR);
            long longitude = Math.round(point.longitude() * FACTOR);
            appendSigned(latitude - previousLatitude, encoded);
            appendSigned(longitude - previousLongitude, encoded);
            previousLatitude = latitude;
            previousLongitude = longitude;
        }
        return encoded.toString();
    }

    // 부호를 최하위 비트로 옮기고 5비트씩 끊어 63을 더한다
    private static void appendSigned(long value, StringBuilder out) {
        long shifted = value < 0 ? ~(value << 1) : value << 1;
        while (shifted >= CONTINUATION) {
            out.append((char) ((CONTINUATION | (shifted & CHUNK_MASK)) + ASCII_OFFSET));
            shifted >>= 5;
        }
        out.append((char) (shifted + ASCII_OFFSET));
    }
}
