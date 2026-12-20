#!/usr/bin/env python3
"""골든 트랙 합성 입력 만들기 — contracts/golden-tracks/<시나리오>/input.json.

같은 씨앗이면 같은 파일이 나온다. 시나리오를 더하거나 고친 뒤에는 입력을 세션 저장소 contracts/에도 복사하고,
세션 저장소에서 기대값을 다시 만들어 두 저장소 contracts/에 넣는다(옛 엔진을 지운 뒤, D-140):
  GOLDEN_UPDATE=true ./gradlew test --tests '*GoldenTrackEquivalenceTest' --rerun

입력 형식은 S3 원본 트랙 봉투(TrackPoint.SCHEMA_VERSION 2)에서 방 · 사용자 식별자를 뺀 것이다 —
익명화한 실제 트랙(anonymize_track.py)도 같은 형식이라 같은 테스트가 읽는다.
"""
import json
import math
import random
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4] / "contracts" / "golden-tracks"
FIELDS = ["sequence", "latitude", "longitude", "altitudeMeters", "accuracyMeters",
          "speedMetersPerSecond", "headingDegrees", "cadenceSpm",
          "currentPaceSecondsPerKm", "recordedAtEpochSecond", "pauseSegment"]
KST = timezone(timedelta(hours=9))
START = datetime(2026, 8, 27, 19, 0, 0, tzinfo=KST)
BASE_LAT, BASE_LON = 37.5, 127.0
# 하버사인이 쓰는 지구 평균 반경 기준의 위도 1도
M_PER_DEG_LAT = 111_194.93
M_PER_DEG_LON = M_PER_DEG_LAT * math.cos(math.radians(BASE_LAT))


class Track:
    """출발점 기준 미터 좌표로 1초마다 좌표를 쌓는다. 실제 위치(north · east)에 GPS 잡음을 얹어 기록한다."""

    def __init__(self, seed, altitude=True, cadence=True):
        self.rng = random.Random(seed)
        self.points = []
        self.north = 0.0
        self.east = 0.0
        self.second = 0
        self.heading = self.rng.uniform(0, 360)
        self.pause_segment = 0
        self.altitude = altitude
        self.cadence = cadence

    def emit(self, accuracy=None, north=None, east=None, speed=0.0):
        n = self.north if north is None else north
        e = self.east if east is None else east
        acc = accuracy if accuracy is not None else round(self.rng.uniform(3, 8), 1)
        noise = acc / 4
        lat = BASE_LAT + (n + self.rng.gauss(0, noise)) / M_PER_DEG_LAT
        lon = BASE_LON + (e + self.rng.gauss(0, noise)) / M_PER_DEG_LON
        alt = None
        if self.altitude:
            # 완만한 언덕 하나(±15m) + 수직 오차
            alt = round(30 + 15 * math.sin(self.north / 400) + self.rng.gauss(0, 1.0), 1)
        cadence = round(170 + self.rng.gauss(0, 4)) if self.cadence and speed > 0 else None
        pace = round(1000 / speed) if speed > 0.5 else None
        self.points.append([
            len(self.points), round(lat, 7), round(lon, 7), alt, acc,
            round(speed, 2) if speed > 0 else None,
            round(self.heading % 360, 1) if speed > 0 else None,
            cadence, pace,
            int((START + timedelta(seconds=self.second)).timestamp()),
            self.pause_segment,
        ])

    def run(self, seconds, speed, accuracy=None):
        """1초마다 speed(m/s)로 달린다 — 방향이 조금씩 돈다."""
        for _ in range(seconds):
            self.heading += self.rng.gauss(0, 3)
            v = max(0.5, speed + self.rng.gauss(0, 0.15))
            self.north += v * math.cos(math.radians(self.heading))
            self.east += v * math.sin(math.radians(self.heading))
            self.second += 1
            self.emit(accuracy=accuracy, speed=v)
        return self

    def stand(self, seconds):
        """제자리에 서 있다 — 좌표는 GPS 잡음만큼 흔들린다."""
        for _ in range(seconds):
            self.second += 1
            self.emit()
        return self

    def pause(self, seconds):
        """일시정지 버튼 — 그동안 좌표가 없고, 다음 좌표부터 구간 번호가 오른다."""
        self.second += seconds
        self.pause_segment += 1
        return self

    def gap(self, seconds, meters):
        """좌표 없이 seconds가 지난 뒤 지금 방향으로 meters 떨어진 곳에서 다시 나타난다."""
        self.north += meters * math.cos(math.radians(self.heading))
        self.east += meters * math.sin(math.radians(self.heading))
        self.second += seconds
        self.emit(speed=meters / seconds)
        return self

    def spike(self, meters):
        """한 좌표만 옆으로 meters 튄다 — 실제 위치는 그대로 1초 지난다."""
        self.second += 1
        side = math.radians(self.heading + 90)
        self.emit(north=self.north + meters * math.cos(side), east=self.east + meters * math.sin(side), speed=3.0)
        return self


def scenarios():
    yield "steady-3k", "평범한 3km — 3m/s 안팎, 잡음 · 언덕 · 케이던스 있음", 3000, "65.0", \
        Track(1).run(1050, 3.0)
    yield "pause-button", "일시정지 버튼 두 번 — 사이 좌표 없음, 다시 출발 위치는 조금 떨어짐", 1500, "58.5", \
        Track(2).run(200, 3.2).pause(90).run(150, 3.0).pause(300).run(200, 3.1)
    yield "gps-spike", "GPS 튐 — 한 좌표씩 80m · 250m 옆으로, 연속 두 좌표 튐 한 번", 1200, "72.0", \
        Track(3).run(120, 3.0).spike(80).run(120, 3.0).spike(250).run(60, 3.0).spike(150).spike(160).run(130, 3.0)
    yield "bad-accuracy", "정확도 나쁜 구간 — 40초 동안 정확도 80m(계산에서 뺌), 경계 50m 근처 좌표 섞임", 1000, "65.0", \
        Track(4).run(120, 3.0).run(40, 3.0, accuracy=80.0).run(30, 3.0, accuracy=49.0).run(30, 3.0, accuracy=51.0).run(120, 3.0)
    yield "observation-gap", "관측 빈칸 — 터널 25초 · 75m(인정), 순간이동 15초 · 400m(거부)", 1500, "65.0", \
        Track(5).run(150, 3.0).gap(25, 75).run(150, 3.0).gap(15, 400).run(150, 3.0)
    yield "stop-light", "신호 대기 두 번 — 제자리 45초 · 90초, 잡음만 있음", 1200, "61.0", \
        Track(6).run(150, 3.0).stand(45).run(150, 3.0).stand(90).run(120, 3.0)
    yield "goal-overshoot", "목표 1km를 넘겨 1.3km까지 — 기록은 목표에서 끊김", 1000, "65.0", \
        Track(7).run(430, 3.0)
    yield "no-altitude", "고도 · 케이던스를 못 재는 단말 — 상승 고도 null", 600, "65.0", \
        Track(8, altitude=False, cadence=False).run(210, 3.0)
    yield "too-short", "최소 거리(100m) 미달 — 기록 없음", 1000, "65.0", \
        Track(9).run(25, 3.0)


def envelope(points):
    first, last = points[0][9], points[-1][9]
    return {
        "schemaVersion": 2,
        "fields": FIELDS,
        "startAt": datetime.fromtimestamp(first, KST).isoformat(),
        "endAt": datetime.fromtimestamp(last, KST).isoformat(),
        "points": points,
    }


def write(path, data):
    # 좌표 한 개를 한 줄로 — 사람이 diff로 읽을 수 있게
    track = data["track"]
    head = {k: v for k, v in data.items() if k != "track"}
    lines = ["{"]
    for k, v in head.items():
        lines.append(f"  {json.dumps(k)}: {json.dumps(v, ensure_ascii=False)},")
    lines.append('  "track": {')
    for k, v in track.items():
        if k != "points":
            lines.append(f"    {json.dumps(k)}: {json.dumps(v)},")
    lines.append('    "points": [')
    rows = [f"      {json.dumps(p)}" for p in track["points"]]
    lines.append(",\n".join(rows))
    lines.append("    ]")
    lines.append("  }")
    lines.append("}")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main():
    names = []
    for name, description, target, weight, track in scenarios():
        directory = ROOT / name
        directory.mkdir(parents=True, exist_ok=True)
        write(directory / "input.json", {
            "description": description,
            "targetDistanceMeters": target,
            "weightKg": weight,
            "track": envelope(track.points),
        })
        names.append(name)
    manifest = ROOT / "scenarios.txt"
    existing = [line.strip() for line in manifest.read_text().splitlines()] if manifest.exists() else []
    # 익명화한 실제 트랙처럼 손으로 더한 시나리오는 지우지 않는다
    merged = names + [n for n in existing if n and n not in names]
    manifest.write_text("\n".join(merged) + "\n", encoding="utf-8")
    print(f"{len(names)}개 시나리오 → {ROOT}")


if __name__ == "__main__":
    main()
