#!/usr/bin/env python3
"""실제 원본 트랙(S3 봉투)을 골든 트랙 입력으로 익명화한다 — contracts/golden-tracks/<이름>/input.json.

지우는 것: 방 · 사용자 식별자(runningRoomId · userId), 실제 위치, 실제 날짜.
  - 좌표는 첫 좌표가 기준점(37.5, 127.0)에 오도록 미터 단위로 옮긴다 — 모양과 거리는 거의 그대로다.
    --rotate로 경로를 돌리면 모양으로 장소를 알아보기도 어렵다(거리는 그대로).
  - 시각은 첫 좌표가 2026-08-27 19:00:00 KST가 되도록 옮긴다 — 좌표 사이 간격은 그대로다.
남기는 것: 순번 · 고도 · 정확도 · 속도 · 방향(돌린 만큼 더함) · 케이던스 · 페이스 · 일시정지 구간 번호.

원본 파일은 저장소 밖에 둔다. 넣은 뒤에는 입력을 세션 저장소 contracts/에도 복사하고,
세션 저장소에서 기대값을 만들어 두 저장소 contracts/에 넣는다(옛 엔진을 지운 뒤, D-140):
  GOLDEN_UPDATE=true ./gradlew test --tests '*GoldenTrackEquivalenceTest' --rerun

사용법:
    python3 .claude/skills/spec-check/scripts/anonymize_track.py 원본.json --name real-5k-01 \
        --target 5000 --weight 65.0 --description "실제 5km — 공원 둘레" [--rotate 137]
"""
import argparse
import json
import math
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from make_golden_tracks import BASE_LAT, BASE_LON, FIELDS, KST, M_PER_DEG_LAT, ROOT, envelope, write  # noqa: E402

START = datetime(2026, 8, 27, 19, 0, 0, tzinfo=KST)


def anonymize(points, rotate_degrees):
    first = points[0]
    lat0, lon0, t0 = first[1], first[2], first[9]
    m_per_deg_lon0 = M_PER_DEG_LAT * math.cos(math.radians(lat0))
    m_per_deg_lon = M_PER_DEG_LAT * math.cos(math.radians(BASE_LAT))
    theta = math.radians(rotate_degrees)
    start = int(START.timestamp())
    result = []
    for p in points:
        north = (p[1] - lat0) * M_PER_DEG_LAT
        east = (p[2] - lon0) * m_per_deg_lon0
        # 시계 방향으로 돌린다 — 방향(heading)도 같은 각만큼 더한다
        rn = north * math.cos(theta) - east * math.sin(theta)
        re = north * math.sin(theta) + east * math.cos(theta)
        q = list(p)
        q[1] = round(BASE_LAT + rn / M_PER_DEG_LAT, 7)
        q[2] = round(BASE_LON + re / m_per_deg_lon, 7)
        if q[6] is not None:
            q[6] = round((q[6] + rotate_degrees) % 360, 1)
        q[9] = start + (p[9] - t0)
        result.append(q)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("source", type=Path)
    parser.add_argument("--name", required=True)
    parser.add_argument("--target", type=int, required=True, help="목표 거리(m) — 방의 목표 거리")
    parser.add_argument("--weight", required=True, help="몸무게(kg) — 실제 값 대신 비슷한 값을 쓴다")
    parser.add_argument("--description", required=True)
    parser.add_argument("--rotate", type=float, default=0.0)
    args = parser.parse_args()

    source = json.loads(args.source.read_text(encoding="utf-8"))
    if source.get("schemaVersion") != 2 or source.get("fields") != FIELDS:
        sys.exit("봉투 형식이 다릅니다 — schemaVersion 2 · TrackPoint.COMPACT_FIELDS만 받는다")
    points = sorted(source["points"], key=lambda p: p[0])
    if not points:
        sys.exit("좌표가 없습니다")

    directory = ROOT / args.name
    if directory.exists():
        sys.exit(f"이미 있는 시나리오입니다: {args.name}")
    directory.mkdir(parents=True)
    write(directory / "input.json", {
        "description": args.description,
        "targetDistanceMeters": args.target,
        "weightKg": args.weight,
        "track": envelope(anonymize(points, args.rotate)),
    })
    manifest = ROOT / "scenarios.txt"
    names = [line.strip() for line in manifest.read_text(encoding="utf-8").splitlines() if line.strip()]
    if args.name not in names:
        names.append(args.name)
        manifest.write_text("\n".join(names) + "\n", encoding="utf-8")
    # 식별자 · 원래 위치는 출력하지 않는다
    print(f"{args.name}: 좌표 {len(points)}개 → {directory / 'input.json'}")


if __name__ == "__main__":
    main()
