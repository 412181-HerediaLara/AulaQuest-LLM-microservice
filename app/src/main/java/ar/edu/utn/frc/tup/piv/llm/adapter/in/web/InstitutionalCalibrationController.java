package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Administrative institutional evidence. Course APIs remain unchanged. */
@RestController
@RequestMapping("${app.api.private-path}/admin/institutional-calibration")
public class InstitutionalCalibrationController {
  /** Corridas y perfil de calibración a nivel plataforma (no por curso). */
  private final CalibrationRunRepository runs;

  /** Fuente del modelo candidato asignado para calibrar. */
  private final ProviderCredentialRepository deployments;

  /** Resuelve la identidad del llamador y exige rol de gestor institucional. */
  private final GoldenSetAuthorization authorization;

  /** @param runsParam repositorio de corridas de calibración institucional.
   * @param deploymentsParam repositorio del que se obtiene el modelo candidato
   * @param authorizationParam resolución de identidad y autorización */
  public InstitutionalCalibrationController(
      CalibrationRunRepository runsParam,
      ProviderCredentialRepository deploymentsParam,
      GoldenSetAuthorization authorizationParam) {
    this.runs = runsParam;
    this.deployments = deploymentsParam;
    this.authorization = authorizationParam;
  }

  /** Obtiene el perfil de calibración institucional configurado (rúbrica y
   * golden set vigentes).
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el perfil configurado.
   * @throws IllegalStateException si no hay perfil institucional */
  @GetMapping("/profile")
  public CalibrationRunRepository.Profile profile(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.requireInstitutionalManager(headers);
    return runs.profile()
        .orElseThrow(() -> new IllegalStateException("No hay perfil institucional configurado"));
  }

  /** Configura el perfil de calibración institucional (rúbrica y golden set a
   * usar).
   * @param request versión de rúbrica y de golden set a configurar.
   * @param headers cabeceras HTTP con la identidad del llamador. */
  @PostMapping("/profile")
  public void configure(@RequestBody ProfileRequest request, @RequestHeader MultiValueMap<String, String> headers) {
    CallerIdentity actor = authorization.requireInstitutionalManager(headers);
    runs.profile(request.goldenSetVersionId(), request.rubricVersionId(), actor.delegatedUserId());
  }

  /** Lista las corridas de calibración institucional (a nivel plataforma).
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las corridas institucionales. */
  @GetMapping("/runs")
  public Page list(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.requireInstitutionalManager(headers);
    return new Page(runs.listPlatform());
  }

  /** Encola una nueva corrida de calibración institucional contra el perfil y
   * modelo candidato configurados.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @param key clave de idempotencia para evitar corridas duplicadas.
   * @return 202 Accepted con la corrida encolada.
   * @throws IllegalStateException si no hay perfil institucional */
  @PostMapping("/runs")
  public ResponseEntity<CalibrationRunRepository.Run> create(
      @RequestHeader MultiValueMap<String, String> headers, @RequestHeader("Idempotency-Key") UUID key) {
    CallerIdentity actor = authorization.requireInstitutionalManager(headers);
    var profile =
        runs.profile()
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "Configure el perfil institucional antes de calibrar"));
    var target =
        deployments
            .calibrationTarget()
            .orElseThrow(
                () -> new IllegalStateException("Seleccione un modelo candidato para calibrar"));
    return ResponseEntity.accepted()
        .body(
            runs.createPlatform(
                new CalibrationRunRepository.CalibrationTarget(
                    profile.rubricVersionId(), profile.goldenSetVersionId(), target.id()),
                key,
                actor.delegatedUserId()));
  }

  /** Obtiene el detalle de una corrida de calibración institucional, con el
   * error por dimensión.
   * @param runId corrida institucional a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la corrida y sus errores por dimensión.
   * @throws IllegalStateException si no existe o no es institucional */
  @GetMapping("/runs/{runId}")
  public RunDetail get(@PathVariable UUID runId, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.requireInstitutionalManager(headers);
    var run =
        runs.byId(runId)
            .filter(r -> "PLATFORM".equals(r.stage()))
            .orElseThrow(() -> new IllegalStateException("La corrida institucional no existe"));
    return new RunDetail(run, runs.dimensionErrors(runId));
  }

  /** @param goldenSetVersionId versión de golden set a usar como perfil
   * @param rubricVersionId versión de rúbrica a usar como perfil */
  public record ProfileRequest(UUID goldenSetVersionId, UUID rubricVersionId) { }

  /** @param items corridas de calibración institucional. */
  public record Page(List<CalibrationRunRepository.Run> items) { }

  /** @param run la corrida de calibración institucional.
   * @param dimensionErrors error de calibración por dimensión de rúbrica. */
  public record RunDetail(
      CalibrationRunRepository.Run run, Map<Dimension, BigDecimal> dimensionErrors) { }
}
