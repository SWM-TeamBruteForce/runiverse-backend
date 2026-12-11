#!/usr/bin/env python3
"""동기 호출 허용 목록 검사 (경계 검사 규칙 6 — docs/msa/running-session-service/migration.md 「경계 검사」).

서비스 사이는 Kafka로만 주고받고, 동기 호출은 architecture 「동기 호출 허용 목록」에 적힌 것만 허용한다(D-52).
HTTP 클라이언트가 외부 API(OAuth · 날씨)를 부르는지 다른 서비스를 부르는지는 코드만으로 가를 수 없다.
그래서 HTTP 클라이언트를 쓰는 파일을 모두 아래 ALLOWED에 적게 하고, 적을 때 분류를 붙인다:
  - "외부"  — 회사 밖 API
  - "#4" 같은 번호 — 「동기 호출 허용 목록」의 그 행
목록에 없는 파일이 HTTP 클라이언트를 쓰면 위반이다 — 목록을 고친 diff가 리뷰에서 사람이 보는 지점이다.
목록에 있지만 파일이 없거나 더는 HTTP 클라이언트를 쓰지 않으면 그것도 위반이다(목록이 낡지 않게).

보는 것: 주석을 뺀 src/main 자바 코드의 RestClient · WebClient · RestTemplate · java.net.http.HttpClient ·
HttpURLConnection · @HttpExchange · @FeignClient.

CI 관문이다 — 위반이 있으면 종료 코드 1, 검사를 못 하면(경로 없음) 종료 코드 2다.

사용법:
    python3 .claude/skills/spec-check/scripts/check_sync_calls.py [저장소_루트]
"""
import re
import sys
from pathlib import Path

APPS = {
    "메인": "running-service",
    "세션": "running-session-service",
}
# src/main/java 아래 경로 → 분류. 서비스 사이 호출을 더할 때는 architecture 「동기 호출 허용 목록」 번호를 적는다
ALLOWED = {
    "메인": {
        "com/runiverse/running_service/infrastructure/oauth/OauthRestClientConfig.java": "외부",
        "com/runiverse/running_service/infrastructure/oauth/kakao/KakaoOauthClient.java": "외부",
        "com/runiverse/running_service/infrastructure/weather/OpenMeteoWeatherClient.java": "외부",
    },
    "세션": {
        "com/runiverse/running_session/infrastructure/weather/OpenMeteoWeatherClient.java": "외부",
    },
}
CATEGORY_RE = re.compile(r"^(외부|#\d+)$")
CLIENT_RE = re.compile(
    r"\b(RestClient|WebClient|RestTemplate|HttpURLConnection)\b"
    r"|\bjava\.net\.http\.HttpClient\b"
    r"|@(HttpExchange|FeignClient)\b"
)
# 문자열 안의 // · /* 를 주석으로 오인하지 않게 문자열을 먼저 건너뛴다
TOKEN_RE = re.compile(r'"""(?:.|\n)*?"""|"(?:[^"\\\n]|\\.)*"|//[^\n]*|/\*(?:.|\n)*?\*/', re.S)


def strip_comments(source: str) -> str:
    return TOKEN_RE.sub(lambda m: m.group(0) if m.group(0).startswith('"') else " ", source)


def uses_client(path: Path) -> bool:
    return bool(CLIENT_RE.search(strip_comments(path.read_text(encoding="utf-8"))))


def main() -> int:
    root = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(".")
    violations = []
    checked = 0
    for app, folder in APPS.items():
        java_root = root / folder / "src" / "main" / "java"
        if not java_root.is_dir():
            print(f"검사할 수 없음 — 경로 없음: {java_root}")
            return 2
        allowed = ALLOWED.get(app, {})
        for relative, category in allowed.items():
            if not CATEGORY_RE.match(category):
                violations.append(f"[{app}] 분류가 '외부'나 '#번호'가 아님: {relative} → {category}")
        users = set()
        for path in sorted(java_root.rglob("*.java")):
            checked += 1
            if uses_client(path):
                users.add(path.relative_to(java_root).as_posix())
        for relative in sorted(users - allowed.keys()):
            violations.append(f"[{app}] 허용 목록에 없는 HTTP 클라이언트: {folder}/src/main/java/{relative}")
        for relative in sorted(allowed.keys() - users):
            violations.append(f"[{app}] 허용 목록이 낡음 — 파일이 없거나 HTTP 클라이언트를 쓰지 않음: {relative}")

    print(f"동기 호출 허용 목록 검사 — 자바 파일 {checked}개, 허용 "
          + " · ".join(f"{app} {len(ALLOWED.get(app, {}))}개" for app in APPS))
    if not violations:
        print("  위반 없음")
        return 0
    for violation in violations:
        print(f"  - {violation}")
    print("  새 HTTP 클라이언트면 ALLOWED에 분류('외부' 또는 「동기 호출 허용 목록」 '#번호')와 함께 적는다(D-52)")
    return 1


if __name__ == "__main__":
    sys.exit(main())
