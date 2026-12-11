package com.runiverse.running_session.unit_test.running.golden;

import com.runiverse.running_session.application.running.common.FilteredTrack;
import com.runiverse.running_session.application.running.common.RunningFinishProperties;
import com.runiverse.running_session.application.running.common.TrackAnalysis;
import com.runiverse.running_session.application.running.common.TrackAnalyzer;
import com.runiverse.running_session.application.running.common.TrackFilter;
import com.runiverse.running_session.application.running.common.TrackFilterProperties;
import com.runiverse.running_session.support.GoldenTracks;
import com.runiverse.running_session.support.GoldenTracks.Scenario;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

// 세션 엔진의 끝내기 계산이 골든 기대값과 같은지 본다 — 기대값은 메인의 같은 테스트가 옛 엔진으로 만든다.
// 둘 다 통과하면 두 엔진이 같다(migration 「병행 유지」 3). 여기서 깨지면 기대값을 고치지 말고 두 엔진을 맞추거나
// 의도한 차이를 decisions에 남긴 뒤 메인에서 다시 만든다
@DisplayName("골든 트랙 동등성 — 세션 엔진")
public class GoldenTrackEquivalenceTest {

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

        String expected = GoldenTracks.expected(name).orElseThrow(() -> new AssertionError(
                "골든 기대값 없음 — 메인에서 GOLDEN_UPDATE=true로 만든다: " + name));
        assertThat(actual).isEqualTo(expected);
    }
}
