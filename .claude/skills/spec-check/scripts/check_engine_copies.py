#!/usr/bin/env python3
"""엔진 복사본 검사 (병행 유지 3 — docs/msa/running-session-service/migration.md 「병행 유지」).

세션이 메인에서 복사한 끝내기 계산 클래스가 패키지 이름만 빼고 같은지 본다.
한쪽만 고치면 위반이다 — 둘 다 고치거나, 의도한 차이면 decisions.md에 남기고 INTENDED에 번호와 함께 적는다.
동작이 같은지는 골든 트랙 동등성 테스트(GoldenTrackEquivalenceTest, 두 앱)가 본다 — 이 검사는 코드가 같은지를
값싸게 먼저 본다. 골든 입력이 지나가지 않는 길의 한쪽 수정도 여기서 걸린다.

CI 관문이다 — 위반이 있으면 종료 코드 1, 파일이 없어 검사할 수 없으면 종료 코드 2다.
INTENDED에 있는데 이제 같아진 파일도 위반이다 — 목록이 낡았다.

사용법:
    python3 .claude/skills/spec-check/scripts/check_engine_copies.py [저장소_루트]
"""
import difflib
import sys
from pathlib import Path

MAIN_ROOT = "running-service/src/main/java/com/runiverse/running_service"
SESSION_ROOT = "running-session-service/src/main/java/com/runiverse/running_session"
MAIN_PACKAGE = "running_service"
SESSION_PACKAGE = "running_session"

# TrackFilter · TrackAnalyzer와 그 둘이 부르는 계산 클래스, 결과 레코드, 칼로리 · 폴리라인, 콤보 판정
ENGINE = [
    "application/running/common/BoundaryPoint.java",
    "application/running/common/CalorieCalculator.java",
    "application/running/common/FilteredTrack.java",
    "application/running/common/PolylineDecoder.java",
    "application/running/common/PolylineEncoder.java",
    "application/running/common/RouteSegmenter.java",
    "application/running/common/RunningFinishProperties.java",
    "application/running/common/SplitAssembler.java",
    "application/running/common/TrackAnalysis.java",
    "application/running/common/TrackAnalyzer.java",
    "application/running/common/TrackDistance.java",
    "application/running/common/TrackFilter.java",
    "application/running/common/TrackFilterProperties.java",
    "application/running/common/TrackFilterSummary.java",
    "application/running/common/TrackResampler.java",
    "application/running/port/out/RoutePoint.java",
    "application/running/port/out/TrackPoint.java",
    "application/running/command/combo/RunningComboEvaluator.java",
    "application/running/command/combo/RunningComboPresence.java",
    "application/running/command/combo/RunningComboProperties.java",
]

# 의도한 차이 — 경로: decisions 번호와 이유
INTENDED = {
    "application/running/common/RunningFinishProperties.java":
        "D-97 — 조기 종료 제재 길이(cooldown)는 메인 설정이고, 세션은 방 확정이 실어 온 방의 값을 쓴다",
}


def normalized(path: Path, package: str) -> list:
    return path.read_text(encoding="utf-8").replace(package, "<pkg>").splitlines()


def main() -> int:
    root = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[4]
    missing = [p for p in INTENDED if p not in ENGINE]
    if missing:
        print(f"INTENDED에 있지만 ENGINE에 없는 파일: {missing}", file=sys.stderr)
        return 2
    violations = []
    for relative in ENGINE:
        main_file = root / MAIN_ROOT / relative
        session_file = root / SESSION_ROOT / relative
        for f in (main_file, session_file):
            if not f.is_file():
                print(f"파일이 없습니다: {f.relative_to(root)} — 옮겼거나 지웠으면 ENGINE을 고친다", file=sys.stderr)
                return 2
        diff = list(difflib.unified_diff(
            normalized(main_file, MAIN_PACKAGE), normalized(session_file, SESSION_PACKAGE),
            fromfile=f"메인/{relative}", tofile=f"세션/{relative}", lineterm="", n=1))
        if relative in INTENDED:
            if not diff:
                violations.append((relative, "의도한 차이로 적혀 있지만 이제 같다 — INTENDED에서 뺀다", []))
            continue
        if diff:
            violations.append((relative, "메인과 세션이 다르다 — 둘 다 고치거나 의도한 차이를 decisions와 INTENDED에 남긴다", diff))

    if violations:
        for relative, reason, diff in violations:
            print(f"✗ {relative}: {reason}")
            for line in diff[:40]:
                print(f"    {line}")
            if len(diff) > 40:
                print(f"    … {len(diff) - 40}줄 더")
        print(f"\n엔진 복사본 위반 {len(violations)}건")
        return 1
    print(f"엔진 복사본 {len(ENGINE)}개 확인 — 의도한 차이 {len(INTENDED)}개 외 모두 같음")
    return 0


if __name__ == "__main__":
    sys.exit(main())
