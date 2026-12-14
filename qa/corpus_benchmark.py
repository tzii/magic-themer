#!/usr/bin/env python3
"""
CLI wrapper to execute Magic Themer's real-pack corpus benchmark via Gradle
(exercising AppFilterParser, DrawableListParser, ThemeMappingSelector,
ThemeDynamicAssets, and ThemeArchive on real icon pack APKs).

Usage:
  python qa/corpus_benchmark.py --corpus-dir <dir> [--out <results.json>] [--strict]
"""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path


def main() -> int:
    parser = argparse.ArgumentParser(description="Run Magic Themer 30-pack real corpus benchmark.")
    parser.add_argument("--corpus-dir", required=True, help="Directory containing real icon pack .apk files")
    parser.add_argument("--out", help="Optional JSON output file path")
    parser.add_argument("--strict", action="store_true", help="Fail non-zero on any crash, blank PNG, or non-192x192 PNG")
    args = parser.parse_args()

    repo_root = Path(__file__).resolve().parent.parent
    gradlew = repo_root / ("gradlew.bat" if os.name == "nt" else "gradlew")

    corpus_dir = str(Path(args.corpus_dir).resolve())
    env = os.environ.copy()
    env["MAGIC_THEMER_CORPUS_DIR"] = corpus_dir

    cmd = [
        str(gradlew),
        ":app:testDebugUnitTest",
        "--rerun",
        "--info",
        f"-Dmagicthemer.corpusDir={corpus_dir}",
        "--tests",
        "dev.magicthemer.CorpusBenchmarkTest.benchmarkRealCorpus",
    ]
    if args.out:
        out_path = str(Path(args.out).resolve())
        env["MAGIC_THEMER_CORPUS_OUT"] = out_path
        cmd.append(f"-Dmagicthemer.corpusOut={out_path}")
    if args.strict:
        env["MAGIC_THEMER_CORPUS_STRICT"] = "true"
        cmd.append("-Dmagicthemer.corpusStrict=true")

    proc = subprocess.run(cmd, cwd=repo_root, env=env, text=True, capture_output=True)
    # Extract the benchmark table cleanly from Gradle --info stdout
    table_lines = []
    in_table = False
    for line in proc.stdout.splitlines():
        if "MAGIC THEMER REAL-PACK CORPUS BENCHMARK" in line or line.startswith("=========="):
            in_table = True
        if in_table:
            if line.startswith("CorpusBenchmarkTest >") or line.startswith("Gradle Test Executor"):
                break
            table_lines.append(line)
    if table_lines:
        print("\n".join(table_lines))
    else:
        print(proc.stdout[-8000:])
    if proc.returncode != 0:
        print(proc.stderr, file=sys.stderr)
        return proc.returncode
    # Fail loudly if the JUnit test was skipped (e.g. missing property or empty corpus)
    if "CorpusBenchmarkTest > benchmarkRealCorpus SKIPPED" in proc.stdout or not any("TOTAL: packs=" in l for l in table_lines):
        print("ERROR: CorpusBenchmarkTest did not execute any packs (skipped or missing TOTAL line).", file=sys.stderr)
        return 2
    if any("TOTAL: packs=0," in l for l in table_lines):
        print("ERROR: CorpusBenchmarkTest ran 0 packs.", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
