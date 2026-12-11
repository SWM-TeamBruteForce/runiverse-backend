#!/usr/bin/env python3
"""DB 경계 검사 (경계 검사 규칙 5 — docs/msa/running-session-service/migration.md 「경계 검사」).

메인(running-service)과 러닝 세션(running-session-service)은 DB가 다르다.
한쪽 src/main의 SQL · JPQL 문자열이 다른 쪽에만 있는 테이블 · 엔티티를 쓰면 위반이다.
import를 피한 결합(문자열 안 조인)은 컴파일이 막지 못해 여기서 본다.

테이블 목록은 코드에서 뽑는다 — 손으로 고치는 목록은 없다.
  - @Table(name = "...") 이름
  - @Entity 클래스 이름(JPQL은 엔티티 이름을 쓴다) → 그 클래스의 테이블
  - src/main/resources 아래 *.sql의 CREATE TABLE 이름
  - 앱 밖에서 그 DB에 만드는 표의 SQL(EXTRA_DDL) — 메인 CDC heartbeat 표는 손 SQL이 만든다
두 앱에 모두 있는 이름(사본 · inbox 등)은 어느 쪽이 써도 위반이 아니다.

보는 참조: 주석을 뺀 문자열 리터럴 · 텍스트 블록 안의 FROM · JOIN · INTO · UPDATE · TABLE 뒤 이름.
이어 붙여 만든 SQL은 조각마다 본다 — 조각이 갈라 놓은 이름은 놓칠 수 있다.

CI 관문이다 — 위반이 있으면 종료 코드 1, 검사를 못 하면(경로 없음) 종료 코드 2다.

사용법:
    python3 .claude/skills/spec-check/scripts/check_db_boundary.py [저장소_루트]
"""
import re
import sys
from pathlib import Path

APPS = {
    "메인": "running-service",
    "세션": "running-session-service",
}
# 앱 소스 밖에서 그 앱 DB에 만드는 표 — 로컬 · E2E가 돌리는 SQL을 정본으로 본다(test · 운영은 같은 손 SQL)
EXTRA_DDL = {
    "메인": ["e2e_test/sql/main-cdc.sql"],
}
# 텍스트 블록을 먼저, 그다음 일반 문자열 — 이스케이프된 따옴표는 건너뛴다
STRING_RE = re.compile(r'"""(.*?)"""|"((?:[^"\\\n]|\\.)*)"', re.S)
TABLE_RE = re.compile(r'@Table\s*\(\s*(?:[^)]*?\bname\s*=\s*)"(\w+)"', re.S)
ENTITY_RE = re.compile(r"@Entity\b(?:\s*\(\s*name\s*=\s*\"(\w+)\"\s*\))?")
CLASS_RE = re.compile(r"\bclass\s+(\w+)")
CREATE_RE = re.compile(r"\bcreate\s+table\s+(?:if\s+not\s+exists\s+)?(?:\w+\.)?(\w+)", re.I)
REFERENCE_RE = re.compile(r"\b(?:from|join|into|update|table)\s+(?:\w+\.)?([A-Za-z_]\w*)", re.I)


class CheckError(Exception):
    """검사를 할 수 없는 상태 — 종료 코드 2."""


def strip_comments(text: str) -> str:
    # 문자열 안의 // (URL 등)를 주석으로 지우지 않도록 문자열은 그대로 두고 주석만 뺀다
    out, i = [], 0
    pattern = re.compile(r'"""(?:.*?)"""|"(?:[^"\\\n]|\\.)*"|//[^\n]*|/\*.*?\*/', re.S)
    for m in pattern.finditer(text):
        out.append(text[i:m.start()])
        token = m.group(0)
        out.append(token if token.startswith('"') else " ")
        i = m.end()
    out.append(text[i:])
    return "".join(out)


def java_files(app_dir: Path):
    src = app_dir / "src/main/java"
    if not src.is_dir():
        raise CheckError(f"소스 폴더가 없습니다: {src}")
    return sorted(src.rglob("*.java"))


def owned_names(app_dir: Path, extra_ddl=()) -> set:
    """이 앱 DB에 있는 테이블 이름과, JPQL이 쓰는 엔티티 이름(소문자)."""
    names = set()
    for f in java_files(app_dir):
        code = strip_comments(f.read_text(encoding="utf-8"))
        entity = ENTITY_RE.search(code)
        if not entity:
            continue
        table = TABLE_RE.search(code)
        if table:
            names.add(table.group(1).lower())
        cls = CLASS_RE.search(code, entity.end())
        if cls:
            names.add(cls.group(1).lower())
        if entity.group(1):
            names.add(entity.group(1).lower())
    resources = app_dir / "src/main/resources"
    if resources.is_dir():
        for sql in sorted(resources.rglob("*.sql")):
            names.update(n.lower() for n in CREATE_RE.findall(sql.read_text(encoding="utf-8")))
    for sql in extra_ddl:
        if not sql.is_file():
            raise CheckError(f"DDL 파일이 없습니다: {sql}")
        names.update(n.lower() for n in CREATE_RE.findall(sql.read_text(encoding="utf-8")))
    return names


def references_in(path: Path) -> set:
    code = strip_comments(path.read_text(encoding="utf-8"))
    found = set()
    for m in STRING_RE.finditer(code):
        literal = m.group(1) if m.group(1) is not None else m.group(2)
        found.update(n.lower() for n in REFERENCE_RE.findall(literal))
    return found


def find_violations(root: Path):
    """({앱: 이 앱만 가진 이름 수}, [(앱, 파일, [다른 쪽에만 있는 이름])])."""
    dirs = {app: root / path for app, path in APPS.items()}
    owned = {app: owned_names(d, [root / p for p in EXTRA_DDL.get(app, [])]) for app, d in dirs.items()}
    hits = []
    for app, d in dirs.items():
        others = set().union(*(owned[o] for o in owned if o != app))
        foreign = others - owned[app]
        for f in java_files(d):
            used = sorted(references_in(f) & foreign)
            if used:
                hits.append((app, f.relative_to(root).as_posix(), used))
    only = {app: len(owned[app] - set().union(*(owned[o] for o in owned if o != app))) for app in owned}
    return only, hits


def main():
    if len(sys.argv) > 2:
        print("사용법: python3 .claude/skills/spec-check/scripts/check_db_boundary.py [저장소_루트]",
              file=sys.stderr)
        return 2
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".").resolve()
    try:
        only, hits = find_violations(root)
    except CheckError as e:
        print(f"DB 경계 검사 못 함: {e}", file=sys.stderr)
        return 2

    summary = " · ".join(f"{app}만 {count}개" for app, count in only.items())
    print(f"DB 경계 검사 — 한쪽에만 있는 테이블 · 엔티티 이름: {summary}")
    if not hits:
        print("  위반 없음")
        return 0
    for app, path, used in hits:
        print(f"  - [{app}] {path}")
        for name in used:
            print(f"      {name}")
    print(f"\n위반 {len(hits)}개 파일 — 다른 서비스의 테이블은 SQL로 읽지 않는다. "
          f"이벤트 계약(api-spec 14)으로 받은 사본을 읽는다")
    return 1


if __name__ == "__main__":
    sys.exit(main())
