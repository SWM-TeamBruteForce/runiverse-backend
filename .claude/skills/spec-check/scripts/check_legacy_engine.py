#!/usr/bin/env python3
"""옛 엔진 경계 검사 (경계 검사 규칙 3 — docs/msa/running-session-service/migration.md 「경계 검사」).

running-service/legacy-engine.txt에 적힌 옛 엔진(M8에 지울 클래스)을
기준 커밋 뒤에 새로 생긴 running-service/src/main 파일이 쓰면 위반이다.
기존 파일은 보지 않는다 — 이미 얽힌 파일은 M8에 줄인다.

보는 참조: import(일반 · static · *), 코드 안 전체 이름(FQCN), import 없이 쓰는 같은 패키지 이름.

check_conventions.py와 달리 CI 관문이다 — 위반이 있으면 종료 코드 1이다.
사용법·경로·기준 커밋 오류는 검사 미실행이라 종료 코드 2다.

사용법:
    python3 .claude/skills/spec-check/scripts/check_legacy_engine.py [저장소_루트]
"""
import re
import subprocess
import sys
from pathlib import Path

LIST_FILE = "running-service/legacy-engine.txt"
SRC_ROOT = "running-service/src/main/java"
BASELINE_RE = re.compile(r"^@baseline\s+([0-9a-f]{7,40})\s*$")
PACKAGE_RE = re.compile(r"^\s*package\s+([\w.]+)\s*;", re.M)
IMPORT_RE = re.compile(r"^\s*import\s+(static\s+)?([\w.]+(?:\.\*)?)\s*;", re.M)
COMMENT_RE = re.compile(r"//[^\n]*|/\*.*?\*/", re.S)


class CheckError(Exception):
    """검사를 할 수 없는 상태 — 종료 코드 2."""


def fqcn_of(path: Path, src_root: Path) -> str:
    return ".".join(path.relative_to(src_root).with_suffix("").parts)


def load_list(root: Path):
    """목록 파일을 읽어 (기준 커밋, 옛 엔진 FQCN 집합)을 돌려준다. 없는 항목은 오류다 — 목록이 낡았다."""
    list_path = root / LIST_FILE
    if not list_path.is_file():
        raise CheckError(f"목록 파일이 없습니다: {LIST_FILE}")
    src_root = root / SRC_ROOT
    baseline = None
    engine = set()
    for number, raw in enumerate(list_path.read_text(encoding="utf-8").splitlines(), start=1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        matched = BASELINE_RE.match(line)
        if matched:
            baseline = matched.group(1)
            continue
        if line.endswith("/**"):
            package_dir = src_root / line[:-3]
            files = sorted(package_dir.rglob("*.java")) if package_dir.is_dir() else []
            if not files:
                raise CheckError(f"{LIST_FILE}:{number} 패키지에 파일이 없습니다: {line}")
            engine.update(fqcn_of(f, src_root) for f in files)
        else:
            if not (src_root / (line.replace(".", "/") + ".java")).is_file():
                raise CheckError(f"{LIST_FILE}:{number} 클래스가 없습니다: {line}")
            engine.add(line)
    if baseline is None:
        raise CheckError(f"{LIST_FILE}에 @baseline 줄이 없습니다")
    return baseline, engine


def git(root: Path, *args: str) -> str:
    result = subprocess.run(["git", *args], cwd=root, capture_output=True, text=True)
    if result.returncode != 0:
        raise CheckError(f"git {' '.join(args)} 실패: {result.stderr.strip()}")
    return result.stdout


def new_files(root: Path, baseline: str):
    """기준 커밋 뒤에 생긴 파일 — 커밋한 것 · 스테이징한 것 · 추적하지 않는 것 모두."""
    try:
        git(root, "cat-file", "-e", f"{baseline}^{{commit}}")
    except CheckError:
        raise CheckError(
            f"기준 커밋 {baseline[:8]}을 찾지 못했습니다 — CI는 checkout에 fetch-depth: 0이 필요합니다")
    added = set(git(root, "diff", "--name-only", "--diff-filter=A", baseline, "--", SRC_ROOT).split())
    added |= set(git(root, "ls-files", "--others", "--exclude-standard", "--", SRC_ROOT).split())
    return sorted(root / p for p in added if p.endswith(".java") and (root / p).is_file())


def violations_in(path: Path, src_root: Path, engine: set):
    """한 파일이 쓰는 옛 엔진 클래스. 자기 자신이 목록이면 보지 않는다."""
    if fqcn_of(path, src_root) in engine:
        return []
    text = COMMENT_RE.sub("", path.read_text(encoding="utf-8"))
    found = set()

    engine_packages = {fqcn.rsplit(".", 1)[0] for fqcn in engine}
    for is_static, target in IMPORT_RE.findall(text):
        if target.endswith(".*"):
            base = target[:-2]
            # import pkg.* — 그 패키지에 옛 엔진이 있으면 이름을 쓰는지 아래에서 본다
            if not is_static and base in engine_packages:
                for fqcn in engine:
                    if fqcn.rsplit(".", 1)[0] == base and re.search(
                            rf"\b{re.escape(fqcn.rsplit('.', 1)[1])}\b", IMPORT_RE.sub("", text)):
                        found.add(fqcn)
            elif is_static and base in engine:
                found.add(base)
            continue
        if target in engine:
            found.add(target)
        elif is_static and target.rsplit(".", 1)[0] in engine:
            found.add(target.rsplit(".", 1)[0])

    body = IMPORT_RE.sub("", text)
    for fqcn in engine:
        if re.search(rf"\b{re.escape(fqcn)}\b", body):
            found.add(fqcn)

    # 같은 패키지는 import 없이 쓴다 — 목록 클래스와 남는 클래스가 섞인 패키지가 있다
    package = PACKAGE_RE.search(text)
    if package:
        for fqcn in engine:
            owner, simple = fqcn.rsplit(".", 1)
            if owner == package.group(1) and re.search(rf"\b{re.escape(simple)}\b", body):
                found.add(fqcn)
    return sorted(found)


def find_violations(root: Path):
    """(기준 커밋, 검사한 새 파일 수, [(파일, [옛 엔진 FQCN])])."""
    baseline, engine = load_list(root)
    src_root = root / SRC_ROOT
    files = new_files(root, baseline)
    hits = []
    for f in files:
        used = violations_in(f, src_root, engine)
        if used:
            hits.append((f.relative_to(root).as_posix(), used))
    return baseline, len(files), hits


def main():
    if len(sys.argv) > 2:
        print("사용법: python3 .claude/skills/spec-check/scripts/check_legacy_engine.py [저장소_루트]",
              file=sys.stderr)
        return 2
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".").resolve()
    try:
        baseline, checked, hits = find_violations(root)
    except CheckError as e:
        print(f"옛 엔진 경계 검사 못 함: {e}", file=sys.stderr)
        return 2

    print(f"옛 엔진 경계 검사 — 기준 {baseline[:8]} 뒤 새 파일 {checked}개")
    if not hits:
        print("  위반 없음")
        return 0
    for path, used in hits:
        print(f"  - {path}")
        for fqcn in used:
            print(f"      {fqcn}")
    print(f"\n위반 {len(hits)}개 파일 — 새 코드는 옛 엔진(M8에 지움)을 쓰지 않는다. "
          f"메인이 분리 뒤에도 쓸 클래스라면 {LIST_FILE}에서 빼는 결정을 먼저 한다")
    return 1


if __name__ == "__main__":
    sys.exit(main())
