#!/usr/bin/env bash
# Retry only transient upstream dependency-download failures. Never hide test/build errors.
set -euo pipefail

if (( $# == 0 )); then
  echo "usage: $0 ./gradlew <args...>" >&2
  exit 2
fi

log_file="$(mktemp)"
started="$(mktemp)"
trap 'rm -f "$log_file" "$started"' EXIT

# Gradle's short test output omits the HTTP status for Robolectric SDK downloads.
# Retry only if fresh JUnit reports explain every failure in this invocation.
transient_failure() {
  if ! grep -q 'MavenArtifactFetcher.java:' "$log_file"; then
    grep -Eiq '(Received status code (429|502|503|504)|Server returned HTTP response code: (429|502|503|504)|Gateway Time-out|Read timed out|SocketTimeoutException|Connection reset|Temporary failure in name resolution|Downloading from .* failed: timeout)' "$log_file"
    return
  fi
  python3 - "$log_file" "$started" <<'PY'
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

log, marker = map(pathlib.Path, sys.argv[1:])
totals = re.findall(r"\b\d+ tests? completed, (\d+) failed\b", log.read_text(errors="replace"))
if len(totals) != 1 or int(totals[0]) == 0:
    sys.exit(1)
start = marker.stat().st_mtime_ns
reports = pathlib.Path("app/build/test-results/testDebugUnitTest")
transient = re.compile(
    r"Caused by: java\.io\.IOException: Server returned HTTP response code: (429|502|503|504) "
    r"for URL: https://(?:repo1\.maven\.org|repo\.maven\.apache\.org)/maven2/org/robolectric/"
)
count = 0
for report in reports.glob("TEST-*.xml"):
    if report.stat().st_mtime_ns <= start:
        continue
    root = ET.parse(report).getroot()
    for failure in root.findall("testcase/failure") + root.findall("testcase/error"):
        if ("Failed to fetch maven artifact org.robolectric:" not in failure.get("message", "")
                or not transient.search(failure.text or "")):
            sys.exit(1)
        count += 1
sys.exit(0 if count == int(totals[0]) else 1)
PY
}

max_attempts=5
for ((attempt=1; attempt<=max_attempts; attempt++)); do
  : > "$log_file"
  : > "$started"
  set +e
  "$@" 2>&1 | tee "$log_file"
  status=${PIPESTATUS[0]}
  set -e
  if (( status == 0 )); then
    exit 0
  fi
  if (( attempt == max_attempts )) || ! transient_failure; then
    echo "::error::Gradle command failed (exit $status); not hiding build/test failures." >&2
    exit "$status"
  fi
  echo "::warning::Transient Gradle dependency download failure, retry $((attempt + 1))/${max_attempts} (checksum verification unchanged)." >&2
  sleep "$(( attempt * 15 ))"
done
