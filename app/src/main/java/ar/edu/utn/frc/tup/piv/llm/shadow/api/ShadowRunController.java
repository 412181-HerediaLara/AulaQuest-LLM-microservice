package ar.edu.utn.frc.tup.piv.llm.shadow.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.shadow.application.ShadowRunService;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import java.util.List;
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

/** E-31: pedir y consultar el shadow del evaluador de un curso. Solo docentes
 * del curso. El resultado es informativo: nada de acá activa una rúbrica ni
 * emite un score. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/shadow-runs")
public class ShadowRunController {
  /** Casos de uso de pedir/consultar corridas de shadow. */
  private final ShadowRunService service;
  /** Resuelve la identidad autenticada a partir de los headers del Gateway. */
  private final GoldenSetAuthorization authorization;
  /** Verifica que el actor sea docente del curso. */
  private final CourseAuthorization courses;

  /** @param serviceParam casos de uso de pedir/consultar corridas de shadow
   * @param authorizationParam resolución de identidad desde los headers
   * @param coursesParam verificación de rol docente sobre el curso */
  public ShadowRunController(
      ShadowRunService serviceParam, GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** Lista las corridas de shadow del curso. Requiere ser docente del curso. No
   * hay puntos de extensión pensados para subclases.
   * @param courseId curso cuyas corridas se listan
   * @param headers headers de identidad inyectados por el Gateway
   * @return las corridas de shadow del curso */
  @GetMapping
  public Page list(@PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    auth(courseId, headers);
    return new Page(service.list(courseId));
  }

  /** Encola una corrida de shadow para el curso. Requiere ser docente.
   * @param courseId curso sobre el que se corre el shadow
   * @param request datos del pedido de corrida
   * @param key clave de idempotencia del pedido
   * @param headers headers de identidad inyectados por el Gateway
   * @return 202 Accepted con la corrida encolada (o la existente */
  @PostMapping
  public ResponseEntity<ShadowRun> create(
      @PathVariable UUID courseId,
      @RequestBody Request request,
      @RequestHeader("Idempotency-Key") UUID key,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = auth(courseId, headers);
    return ResponseEntity.accepted()
        .body(
            service.enqueue(
                courseId,
                new ShadowRunService.Command(
                    request.candidateRubricVersionId(),
                    request.source(),
                    request.goldenSetVersionId(),
                    request.sampleSize(),
                    request.divergenceThreshold()),
                key,
                actor));
  }

  /** Consulta una corrida de shadow del curso. Requiere ser docente del curso.
   * No hay puntos de extensión pensados para subclases.
   * @param courseId curso al que debe pertenecer la corrida
   * @param runId identificador de la corrida
   * @param headers headers de identidad inyectados por el Gateway
   * @return la corrida */
  @GetMapping("/{runId}")
  public ShadowRun get(
      @PathVariable UUID courseId, @PathVariable UUID runId, @RequestHeader MultiValueMap<String, String> headers) {
    auth(courseId, headers);
    return service.get(courseId, runId);
  }

  private CallerIdentity auth(UUID courseId, MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courses.requireTeacher(courseId, actor, headers);
    return actor;
  }

  public record Request(
      UUID candidateRubricVersionId,
      ShadowRun.Source source,
      UUID goldenSetVersionId,
      Integer sampleSize,
      Double divergenceThreshold) { }

  public record Page(List<ShadowRun> items) { }
}
