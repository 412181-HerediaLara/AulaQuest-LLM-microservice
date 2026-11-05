#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
started="$(python3 -c 'import time; print(time.time())')"
bash ./mvnw -B -pl app -am test-compile failsafe:integration-test failsafe:verify \
  -Dit.test=TutorEconomicBudgetIT -Dfailsafe.failIfNoSpecifiedTests=false
python3 - "$started" <<'PY'
from pathlib import Path
import sys
import xml.etree.ElementTree as ET
report = Path('app/target/failsafe-reports/TEST-ar.edu.utn.frc.tup.piv.llm.it.TutorEconomicBudgetIT.xml')
if report.stat().st_mtime < float(sys.argv[1]):
    raise SystemExit('Laboratory report is stale')
suite = ET.parse(report).getroot()
if int(suite.attrib['tests']) <= 0 or any(int(suite.attrib[name]) for name in ('failures', 'errors', 'skipped')):
    raise SystemExit('Expected executed laboratory tests with no failures, errors or skips')
PY
