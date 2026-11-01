package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.CreateBenchmarkCaseRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.ExecuteBenchmarkRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagBenchmarkCaseResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagBenchmarkRunResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagBenchmarkService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** `/admin/rag/benchmark` — suite de benchmarking offline del RAG
 * (LLM-EP09-H08, Taiga #3999). Requiere rol ADMIN, igual que el resto de la
 * administración de RAG (RF-IA-24). Expone disparar una corrida, consultarla y
 * cargar casos de prueba.
 */
@RestController
@RequestMapping("${app.api.private-path}/admin/rag/benchmark")
public class RagBenchmarkController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /**
   * Runner de evaluación del benchmark.
   */
  private final RagBenchmarkService service;
  /**
   * Resolución de identidad y exigencia de rol ADMIN.
   */
  private final GoldenSetAuthorization authorization;
  /** Dueño de la cohorte del cuerpo y permiso de la persona delegada: la ruta
   * no lleva el curso en la URI, así que la detección de rutas de curso no aplica. */
  private final CourseAuthorization courses;

  /** @param serviceParam runner de evaluación del benchmark
   * @param authorizationParam resolución de identidad del llamador
   * @param coursesParam frontera de organización y delegación del curso */
  public RagBenchmarkController(
      RagBenchmarkService serviceParam, GoldenSetAuthorization authorizationParam,
      CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /**
   * Dispara una corrida de evaluación sobre la cohorte indicada. concurrentes)
   * @param idempotencyKey clave de idempotencia opcional (evita corridas
   *     duplicadas
   * @param body cohorte y política opcional de la corrida
   * @return la corrida evaluada con sus KPIs
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag-admin.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/runs")
  public RagBenchmarkRunResponse execute(
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
      @Valid @RequestBody ExecuteBenchmarkRequest body) {
    var actor = authorization.requirePermittedAdminOrService();
    courses.requireDelegatedPermission(body.courseCohortId(), actor);
    return RagBenchmarkRunResponse.from(
        service.execute(
            body.courseCohortId(), body.toPolicy(), RagModality.CON_IA, idempotencyKey, actor));
  }

  /** Consulta una corrida por id.
   * @param runId corrida a consultar
   * @return la corrida con su detalle */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag-admin.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/runs/{runId}")
  public RagBenchmarkRunResponse get(@PathVariable UUID runId) {
    authorization.requirePermittedAdminOrService();
    return RagBenchmarkRunResponse.from(service.find(runId));
  }

  /** Carga un caso de prueba del benchmark.
   * @param body caso a cargar
   * @return el caso persistido */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag-admin.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/cases")
  @ResponseStatus(HttpStatus.CREATED)
  public RagBenchmarkCaseResponse createCase(
      @Valid @RequestBody CreateBenchmarkCaseRequest body) {
    var actor = authorization.requirePermittedAdminOrService();
    courses.requireDelegatedPermission(body.courseCohortId(), actor);
    return RagBenchmarkCaseResponse.from(service.createCase(body.toCase()));
  }
}
