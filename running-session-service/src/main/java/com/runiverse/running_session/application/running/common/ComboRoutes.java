package com.runiverse.running_session.application.running.common;

import com.runiverse.running_session.application.running.port.out.RoutePoint;
import com.runiverse.running_session.domain.running.combo.vo.ComboRoute;

import java.util.Optional;

// 콤보 달성 위치를 기록 경로와 같은 형식(encoded polyline, precision 5)으로 바꾼다 —
// 러닝 DB 보관과 방 콤보 이벤트(14-4)가 같은 값을 싣는다. 기록이 없으면 null
public final class ComboRoutes {

    private ComboRoutes() {
    }

    public static String encode(Optional<ComboRoute> route) {
        return route
                .map(points -> PolylineEncoder.encodePoints(points.points().stream()
                        .map(point -> new RoutePoint(point.latitude(), point.longitude()))
                        .toList()))
                .orElse(null);
    }
}
