$ErrorActionPreference = 'Stop'
$repository = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
Push-Location -LiteralPath $repository
try {
    $started = [DateTime]::UtcNow
    & .\mvnw.cmd -pl app -am test-compile failsafe:integration-test failsafe:verify `
        '-Dit.test=TutorEconomicBudgetIT#administrativeCreditsThenReservedTutorConsumptionSettleAndReplayWithoutAnotherGrant+invalidTutorPriceDoesNotOpenAnAccountOrGrantBeforeRejecting' `
        '-Dfailsafe.failIfNoSpecifiedTests=false'
    if ($LASTEXITCODE -ne 0) {
        throw "Credit laboratory failed with Maven exit code $LASTEXITCODE"
    }
    $report = Get-Item -LiteralPath 'app/target/failsafe-reports/TEST-ar.edu.utn.frc.tup.piv.llm.it.TutorEconomicBudgetIT.xml'
    if ($report.LastWriteTimeUtc -lt $started) {
        throw 'Laboratory report is stale'
    }
    [xml]$results = Get-Content -Raw -LiteralPath $report.FullName
    if ([int]$results.testsuite.tests -ne 3 -or [int]$results.testsuite.failures -ne 0 `
        -or [int]$results.testsuite.errors -ne 0 -or [int]$results.testsuite.skipped -ne 0) {
        throw 'Expected three executed laboratory scenarios with no failures, errors or skips'
    }
} finally {
    Pop-Location
}
