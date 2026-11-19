package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiFunctionsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiFunctionsService.FunctionState;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Panel de funciones de IA del curso para el docente (ADR-032, adenda 2.1):
 * solo lectura. Mismo permiso y mismos docentes que la lectura de las
 * activaciones del curso. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/ai-functions")
public class CourseAiFunctionsController {
  /** Estado de las funciones del curso. */
  private final CourseAiFunctionsService service;
  /** Autorización base para servicios. */
  private final GoldenSetAuthorization authorization;
  /** Docente activo del curso, de la organización del curso. */
  private final CourseAuthorization courses;

  /** @param serviceParam estado de las funciones del curso
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso */
  public CourseAiFunctionsController(CourseAiFunctionsService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso
   * @return una entrada por función, con la activación de quien mira */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE,
          TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public Page list(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    var viewer = courses.requireCourseManager(courseId, authorization::require);
    return new Page(service.view(courseId, viewer.delegatedUserId()).stream()
        .map(CourseAiFunctionsController::item).toList());
  }

  private static Item item(FunctionState state) {
    var pending = state.pendingChange() == null ? null
        : new Pending(state.pendingChange().mode(), state.pendingChange().effectiveAt());
    var fallback = state.fallback();
    var activation = state.activation() == null ? null
        : new ActivationItem(state.activation().enabled(), state.activation().status(),
            state.activation().suspendedReason(), state.activation().studentCapUsd(),
            state.activation().studentCapPeriod(), state.activation().termsVersion(),
            state.activation().acceptedAt());
    return new Item(state.function().name(), state.effectiveStatus(), state.unavailableReason(), state.effectiveMode(), pending,
        new FallbackItem(fallback.enabled(), fallback.capUsd(), fallback.capPeriod(), fallback.remainingUsd()),
        activation, state.ragIndexModel(), state.calibratedModel());
  }

  /** @param items una entrada por función */
  public record Page(List<Item> items) { }

  // Una función del curso: estado efectivo (AVAILABLE, DEGRADED o
  // UNAVAILABLE), modo de hoy, cambio programado, respaldo con su saldo y la
  // activación de quien mira (nunca la de otro docente). El modelo del índice
  // RAG va solo en EMBEDDING y el calibrado solo en EVALUATOR.
  public record Item(String function, @JsonProperty("effective_status") String effectiveStatus,
      @JsonProperty("unavailable_reason") String unavailableReason, @JsonProperty("effective_mode") String effectiveMode,
      @JsonProperty("pending_change") Pending pendingChange,
      FallbackItem fallback, ActivationItem activation, @JsonProperty("rag_index_model") String ragIndexModel,
      @JsonProperty("calibrated_model") String calibratedModel) { }

  /** @param mode modo al que pasa
   * @param effectiveAt desde cuándo rige */
  public record Pending(String mode, @JsonProperty("effective_at") Instant effectiveAt) { }

  /** @param enabled si hay respaldo a la organización
   * @param capUsd tope en USD
   * @param capPeriod período del tope
   * @param remainingUsd saldo del período */
  public record FallbackItem(boolean enabled, @JsonProperty("cap_usd") BigDecimal capUsd,
      @JsonProperty("cap_period") String capPeriod, @JsonProperty("remaining_usd") BigDecimal remainingUsd) { }

  // La activación de quien mira: si está habilitada, su estado, el motivo
  // de la suspensión, el tope por alumno con su período y los términos.
  public record ActivationItem(boolean enabled, String status, @JsonProperty("suspended_reason") String suspendedReason,
      @JsonProperty("student_cap_usd") BigDecimal studentCapUsd,
      @JsonProperty("student_cap_period") String studentCapPeriod,
      @JsonProperty("terms_version") String termsVersion, @JsonProperty("accepted_at") Instant acceptedAt) { }
}
