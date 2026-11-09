<#
.SYNOPSIS
  test-compose-restart.ps1 — Prueba automatizada de reinicio de Compose (H06 / T4)
  Traza: CA3 (persistencia tras reinicio) y CA6 (fallo bloqueante ante pérdida de datos)
#>
param(
  [string]$BaseUrl = $env:BASE_URL,
  [string]$HealthUrl = $env:HEALTH_URL,
  [string]$ProjectName = $env:PROJECT_NAME,
  [switch]$SkipComposeManage
)

# fake-gateway valida la cookie fixture; platform-fixtures resuelve Courses y tokens M2M.
if (-not $BaseUrl) { $BaseUrl = "http://127.0.0.1:50123" }
if (-not $HealthUrl) { $HealthUrl = "http://127.0.0.1:50124" }
if (-not $ProjectName) { $ProjectName = "llm-s1-restart-test" }

$ComposeFiles = @("-f", "compose.yaml", "-f", "compose.workbench.yaml", "-f", "compose.smoke.yaml", "-p", $ProjectName)
$Services = @("llm-service", "fake-gateway", "platform-fixtures")

# La clave AES de credenciales es obligatoria (compose.yaml); si no viene del entorno ni de .env, se genera una descartable.
if (-not $env:LLM_CREDENTIALS_MASTER_KEY) {
  $bytes = New-Object byte[] 32
  [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
  $env:LLM_CREDENTIALS_MASTER_KEY = [Convert]::ToBase64String($bytes)
}
# V215 y los seeds de dev exigen organización; el smoke descarta su base, así que usa una efímera.
if (-not $env:EXISTING_DATA_ORGANIZATION_ID) { $env:EXISTING_DATA_ORGANIZATION_ID = [guid]::NewGuid().ToString() }
if (-not $env:DEV_ORGANIZATION_ID) { $env:DEV_ORGANIZATION_ID = $env:EXISTING_DATA_ORGANIZATION_ID }

$CourseId = "22222222-2222-2222-2222-222222222222"
Write-Host "==================================================================" -ForegroundColor Cyan
Write-Host " [H06*T4] Iniciando prueba automatizada de reinicio de Compose" -ForegroundColor Cyan
Write-Host " Traza: CA3 (persistencia de datos) / CA6 (deteccion de perdida)" -ForegroundColor Cyan
Write-Host "==================================================================" -ForegroundColor Cyan

function Wait-ForHealth {
  param([string]$Url)
  $maxRetries = 30
  $count = 0
  Write-Host -NoNewline "Esperando salud del servicio ($Url/actuator/health)... "
  while ($count -lt $maxRetries) {
    try {
      $resp = Invoke-RestMethod -Uri "$Url/actuator/health" -Method Get -TimeoutSec 3 -ErrorAction Stop
      if ($resp.status -eq "UP") {
        Write-Host " UP!" -ForegroundColor Green
        return $true
      }
    } catch {
      # Unavailable health is retried within the same bounded loop.
    }
    Start-Sleep -Seconds 2
    $count++
    Write-Host -NoNewline "."
  }
  Write-Host " ERROR: El servicio no alcanzo estado UP a tiempo." -ForegroundColor Red
  return $false
}

# Local fixture only: identity is issued by the gateway, never forged in headers.
$headers = @{
  "Content-Type" = "application/json"
  "X-Request-Id" = "h06-restart-test-ps1"
  "traceparent" = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
}
foreach ($target in @($BaseUrl, $HealthUrl)) {
  if (([Uri]$target).Host -notin @('localhost','127.0.0.1','[::1]')) {
    throw 'El smoke solo permite destinos locales.'
  }
}
if ($ProjectName -notmatch '^llm-s1-restart-test(?:-[a-z0-9-]+)?$') {
  throw 'Usar un proyecto descartable llm-s1-restart-test o llm-s1-restart-test-<sufijo>.'
}
$env:FAKE_GATEWAY_HOST_PORT = ([Uri]$BaseUrl).Port.ToString()
$env:SMOKE_MANAGEMENT_PORT = ([Uri]$HealthUrl).Port.ToString()
if (-not $env:SPRING_DATASOURCE_PASSWORD) { $env:SPRING_DATASOURCE_PASSWORD = [Guid]::NewGuid().ToString('N') }
if (-not $SkipComposeManage) {
  $existing = docker ps -aq --filter "label=com.docker.compose.project=$ProjectName"
  if ($LASTEXITCODE -ne 0) { throw "Docker no disponible." }
  $existingVolumes = docker volume ls -q --filter "label=com.docker.compose.project=$ProjectName"
  if ($LASTEXITCODE -ne 0 -or $existing -or $existingVolumes) { throw 'Docker no disponible o proyecto ya ocupado; no se modifica.' }
}

try {
  if (-not $SkipComposeManage) {
    Write-Host "Empaquetando fixtures locales para sus Dockerfiles..."
    & "$PSScriptRoot/../mvnw.cmd" -B -pl labs/infra/platform-fixtures,labs/infra/fake-gateway -am package '-DskipTests'
    if ($LASTEXITCODE -ne 0) { throw "Falló el empaquetado de fixtures." }
    Write-Host "1. Levantando stack con Docker Compose (proyecto: $ProjectName)..."
    docker compose @ComposeFiles up -d --build --wait --wait-timeout 240 @Services
    if ($LASTEXITCODE -ne 0) { throw "Falló el arranque del laboratorio aislado." }
  }

  $healthy = Wait-ForHealth -Url $HealthUrl
  if (-not $healthy) { exit 1 }

  $null = Invoke-RestMethod -Uri "$BaseUrl/lab/login" -Method Post -ContentType 'application/json' -Body '{"personaId":"profesor"}' -SessionVariable labSession

  Write-Host "2. Creando Golden Set de referencia para el curso $CourseId..."
  $createBody = @{ name = "Banco de referencia S1 - Prueba de reinicio" } | ConvertTo-Json
  $createResp = Invoke-RestMethod -Uri "$BaseUrl/api/llm/courses/$CourseId/golden-sets" -Method Post -WebSession $labSession -Headers $headers -Body $createBody

  $versionId = $createResp.id
  if (-not $versionId) {
    Write-Host "ERROR: No se obtuvo el ID de la version del Golden Set creado." -ForegroundColor Red
    exit 1
  }
  Write-Host "   Golden Set creado exitosamente. VersionId: $versionId" -ForegroundColor Green

  Write-Host "3. Cargando caso de referencia en el Golden Set..."
  $casePayload = @{
    transcript = @(
      @{
        role = "STUDENT"
        content = "¿Cómo calculo la complejidad temporal de una búsqueda binaria?"
      }
    )
    challengeContext = @{
      statement = "Explicar complejidad logarítmica"
      expectedKeyPoints = @("división a la mitad", "O(log n)")
    }
    author = "Docente Titular S1"
    reference_scores = @{
      AUTONOMY = 85
      CLARITY = 90
      PROGRESSION = 88
      COMPLIANCE = 92
      EFFICIENCY = 85
    }
    score_justifications = @{
      AUTONOMY = "El estudiante resolvió de forma independiente"
    }
  } | ConvertTo-Json -Depth 5

  $createdCase = Invoke-RestMethod -Uri "$BaseUrl/api/llm/courses/$CourseId/golden-sets/$versionId/cases" -Method Post -WebSession $labSession -Headers $headers -Body $casePayload
  Write-Host "   Caso de referencia insertado correctamente." -ForegroundColor Green

  Write-Host "4. Consultando el Golden Set antes de reiniciar..."
  $listBefore = Invoke-RestMethod -Uri "$BaseUrl/api/llm/courses/$CourseId/golden-sets" -Method Get -WebSession $labSession -Headers $headers
  $foundBefore = $listBefore.items | Where-Object { $_.id -eq $versionId }
  if (-not $foundBefore) {
    Write-Host "ERROR: Golden Set no encontrado en la lista previo al reinicio." -ForegroundColor Red
    exit 1
  }
  Write-Host "   Confirmado: Golden Set $versionId presente previo al reinicio." -ForegroundColor Green

  if (-not $SkipComposeManage) {
    Write-Host "5. Ejecutando reinicio de Compose (docker compose restart)..."
    docker compose @ComposeFiles restart
    if ($LASTEXITCODE -ne 0) { throw "Falló el reinicio del laboratorio." }
    Write-Host "   Reinicio completado. Verificando recuperacion del servicio..."
    $healthyAfter = Wait-ForHealth -Url $HealthUrl
    if (-not $healthyAfter) { exit 1 }
  } else {
    Write-Host "5. [Modo externo] Omitiendo restart de contenedores por parametro SkipComposeManage."
  }

  Write-Host "6. Consultando el Golden Set tras el reinicio del entorno..."
  $listAfter = Invoke-RestMethod -Uri "$BaseUrl/api/llm/courses/$CourseId/golden-sets" -Method Get -WebSession $labSession -Headers $headers
  $foundAfter = $listAfter.items | Where-Object { $_.id -eq $versionId }

  $detailAfter = Invoke-RestMethod -Uri "$BaseUrl/api/llm/courses/$CourseId/golden-sets/$versionId" -Method Get -WebSession $labSession -Headers $headers
  $caseAfter = $detailAfter.cases | Where-Object { $_.id -eq $createdCase.id }
  if (-not $foundAfter -or -not $createdCase.id -or -not $caseAfter) {
    Write-Host "==================================================================" -ForegroundColor Red
    Write-Host " [FALLO CRITICO CA6] El Golden Set $versionId NO persiste tras el reinicio." -ForegroundColor Red
    Write-Host " Se detecto perdida de datos en la base. Bloqueando Review de S1." -ForegroundColor Red
    Write-Host "==================================================================" -ForegroundColor Red
    exit 1
  }

  Write-Host "==================================================================" -ForegroundColor Green
  Write-Host " [EXITO CA3 & CA6] El banco de casos de referencia persistio intacto." -ForegroundColor Green
  Write-Host " Prueba automatizada de reinicio superada en verde." -ForegroundColor Green
  Write-Host "==================================================================" -ForegroundColor Green
  exit 0

} finally {
  if (-not $SkipComposeManage) {
    Write-Host "Limpiando entorno Compose de prueba..."
    docker compose @ComposeFiles down --volumes --remove-orphans 2>$null
  }
}
