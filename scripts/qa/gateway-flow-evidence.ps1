param(
    [Parameter(Mandatory = $true)][string]$ExpectedHead,
    [Parameter(Mandatory = $true)][DateTimeOffset]$GateStartedAt
)

# Lee resultados reales de JUnit. No ejecuta pruebas, no altera datos ni acredita E2E externa.
$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
Push-Location $repoRoot
try {
    $actualHead = (git rev-parse HEAD).Trim()
    if ($actualHead -ne $ExpectedHead) { throw 'El HEAD no coincide con la evidencia solicitada.' }
    $definitions = @(
        @('F01', 'TutorEconomicBudgetIT#completeTutor'),
        @('F02', 'TutorEconomicBudgetIT#(completeTutor|enforceKeepsTheLocal)'),
        @('F03', 'TutorEconomicBudgetIT#personal'),
        @('F04', 'TutorEconomicBudgetIT#ragHttp'),
        @('F05', '(RagModality|RagReindexServiceNoAi|TutorEconomicBudgetIT#courseWithoutAi)'),
        @('F06', '(TutorEconomicBudgetIT#agent|AgentMentionControllerIT)'),
        @('F07', '(AgentChatForumIT|AgentMentionTransactionIT|AgentMentionEventServiceTest)'),
        @('F08', '(RagUploadTransactionIT|RagIngestionServiceBranchesTest)'),
        @('F09', '(RagIngestionJobRepositoryIT|RagIngestionIdempotencyIT|RagIngestionJobWorkerTest)'),
        @('F10', '(RagReindexIT|RagReindexFencingIT)'),
        @('F11', '(RagVisualIndexer|RagOcr|RagTable|RagIngestionServiceBranchesTest#recognizedDiagrams)'),
        @('F12', '(AttemptClosedEvaluationFlowIT|EvaluationExecutionIT|EvaluatorConsumptionAttributionIT)'),
        @('F13', '(DeferredRetryCalibrationGateIT|EvaluatorDownRecoveryIT|CourseBudgetDeferralIT)'),
        @('F14', '(OpenAnswerCorrectionAiIT|OpenAnswerCorrectionFallbackIT|OpenAnswerStatementSearchIT|OpenAnswerEmbeddingBudgetIT)'),
        @('F15', '(PracticalInferenceIT|InferenceExceptionHandlerTest)'),
        @('F16', '(GatewayQuestionModelTest|GatewayQuestionModelPersonalKeyTest|QuestionGenerator|QuestionGeneration)'),
        @('F17', '(AuthoringWorkflowIT|AuthoringCourseAiGateIT|EvaluationPromptDraft)'),
        @('F18', 'EvaluationAppealCorrectionIT'),
        @('F19', '(ModerationResilienceIT|GatewayModerationClassifierTest)'),
        @('F20', '(ModerationQueueRecoveryIT|ModerationRemoderation)'),
        @('F21', '(CalibrationFlowIT|CalibrationPhysicalAccountingIT)'),
        @('F22', 'CalibrationEvaluationRunnerTest'),
        @('F23', '(CalibrationVerificationFlowIT|CalibrationActivationOutboxIT|ManualVerificationRequestServiceTest)'),
        @('F24', '(ShadowEvaluationRunnerTest|ShadowEvaluationRunnerAiDisabledTest)'),
        @('F25', '(RagBenchmarkAdmissionIT|RagBenchmarkBddIT)'),
        @('F26', '(CredentialFlowIT|CredentialEconomicAvailabilityTest|FunctionModelConfig.*Test)'),
        @('F27', '(EconomicLedgerIT|ProviderCost.*IT|EconomicRecovery.*Test)'),
        @('F28', '(CreditConsumptionControllerIT|CourseAiConsumption.*IT)'),
        @('F29', '(EventOutboxKafkaFlowIT|NotificationKafkaRecoveryIT)')
    )
    $cases = @()
    $reportFiles = Get-ChildItem -Path . -Recurse -Filter 'TEST-*.xml' -File |
        Where-Object {
            ($_.FullName -match '[\\/]target[\\/](surefire|failsafe)-reports[\\/]') -and
            ($_.LastWriteTimeUtc -ge $GateStartedAt.UtcDateTime)
        }
    foreach ($file in $reportFiles) {
        [xml]$document = Get-Content -LiteralPath $file.FullName -Raw
        foreach ($test in $document.testsuite.testcase) {
            $outcome = 'APROBADO'
            if ($test.SelectSingleNode('failure') -or $test.SelectSingleNode('error')) { $outcome = 'FALLO' }
            elseif ($test.SelectSingleNode('skipped')) { $outcome = 'OMITIDO' }
            $cases += [pscustomobject]@{
                test = "$($test.classname)#$($test.name)"
                result = $outcome
                report = $file.FullName.Substring($repoRoot.Length + 1)
            }
        }
    }
    $flows = foreach ($definition in $definitions) {
        $selected = @($cases | Where-Object { $_.test -match $definition[1] })
        $outcome = if ($selected.Count -eq 0) { 'BLOQUEADO_SIN_REPORTE' }
            elseif (@($selected | Where-Object result -eq 'FALLO').Count -gt 0) { 'FALLO' }
            elseif (@($selected | Where-Object result -eq 'OMITIDO').Count -gt 0) { 'PARCIAL_CON_OMISIONES' }
            else { 'ESCENARIOS_SELECCIONADOS_APROBADOS' }
        [pscustomobject]@{ flow = $definition[0]; status = $outcome; scenarios = $selected }
    }
    [pscustomobject]@{
        head = $actualHead
        gate_started_at = $GateStartedAt.ToUniversalTime().ToString('o')
        scope = 'Escenarios JUnit ejecutados; no acredita todos los caminos ni E2E interservicios.'
        reports = @($reportFiles).Count
        flows = @($flows)
    } | ConvertTo-Json -Depth 8
}
finally { Pop-Location }
