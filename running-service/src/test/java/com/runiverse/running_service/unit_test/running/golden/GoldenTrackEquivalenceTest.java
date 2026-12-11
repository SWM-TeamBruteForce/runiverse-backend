package com.runiverse.running_service.unit_test.running.golden;

import com.runiverse.running_service.application.running.common.FilteredTrack;
import com.runiverse.running_service.application.running.common.RunningFinishProperties;
import com.runiverse.running_service.application.running.common.TrackAnalysis;
import com.runiverse.running_service.application.running.common.TrackAnalyzer;
import com.runiverse.running_service.application.running.common.TrackFilter;
import com.runiverse.running_service.application.running.common.TrackFilterProperties;
import com.runiverse.running_service.support.GoldenTracks;
import com.runiverse.running_service.support.GoldenTracks.Scenario;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// 옛 엔진(메인)의 끝내기 계산이 골든 기대값과 같은지 본다 — 세션의 같은 테스트가 같은 기대값과 비교해
// 두 엔진이 같다는 것을 보인다(migration 「병행 유지」 3).
// 기대값은 이 테스트로만 만든다: GOLDEN_UPDATE=true ./gradlew test --tests '*GoldenTrackEquivalenceTest' --rerun
@DisplayName("골든 트랙 동등성 — 옛 엔진")
public class GoldenTrackEquivalenceTest {

    private static final boolean UPDATE = "true".equals(System.getenv("GOLDEN_UPDATE"));
    private static final TrackFilterProperties FILTER = GoldenTracks.trackFilterProperties();
    private static final RunningFinishProperties FINISH = GoldenTracks.runningFinishProperties();

    static List<String> scenarios() {
        return GoldenTracks.scenarios();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    @DisplayName("필터 · 분석 결과가 골든 기대값과 같다")
    void matchesGolden(String name) {
        Scenario scenario = GoldenTracks.load(name);

        FilteredTrack filtered = TrackFilter.apply(scenario.points(), FILTER);
        Optional<TrackAnalysis> analysis = TrackAnalyzer.analyze(
                filtered, scenario.targetDistanceMeters(), scenario.weightKg(), FINISH);
        String actual = GoldenTracks.toJson(filtered, analysis, scenario.weightKg());

        if (UPDATE) {
            GoldenTracks.writeExpected(name, actual);
            return;
        }
        String expected = GoldenTracks.expected(name).orElseThrow(() -> new AssertionError(
                "골든 기대값 없음 — 메인에서 GOLDEN_UPDATE=true로 만든다: " + name));
        assertThat(actual).isEqualTo(expected);
    }
}
