package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.BudgetCreditResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditTopUpResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditCoursePoolResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.CreditBulkTopUpResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.EconomicBalanceResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget.ExposureListResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.OrganizationAdministration;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.TutorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ExposureResolutionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.IndividualBudgetService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administración aditiva: ADMIN o pertenencia real del docente, nunca solo su
 * rol.
 */
@RestController
@RequestMapping("/api/llm")
public class IndividualBudgetController {
  /** Historical scope accepted for Back Office service calls. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";

  /** Permission and service scope for this operation. */
  private static final String BUDGET_READ = "llm.budget.read";

  /** Permission and service scope for this operation. */
  private static final String BUDGET_WRITE = "llm.budget.write";

  /** Institutional (ADMIN) economic decisions of the organization. */
  private static final String BUDGET_ADMIN_WRITE = "llm.budget-admin.write";

  /**
   * Prefijo de los recursos de un alumno.
   */
  private static final String STUDENT = "/courses/{course_cohort_id}/ai-budget/students/{student_id}";
  /**
   * Clave pública de cohorte.
   */
  private static final String COHORT_ID = "course_cohort_id";
  /**
   * Clave pública de alumno.
   */
  private static final String STUDENT_ID = "student_id";
  /**
   * Header compartido por los dos contratos de recarga.
   */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /**
   * Servicio de aplicación.
   */
  private final IndividualBudgetService service;
  /**
   * Identidad de Gateway.
   */
  private final GoldenSetAuthorization authorization;
  /**
   * Membresía y permisos de escritura.
   */
  private final CourseAuthorization courses;
  /**
   * Compatibilidad M2M de la vista propia.
   */
  private final TutorGatewayAuthorization learners;
  /**
   * Organization administration, decided by permission.
   */
  private final OrganizationAdministration administration;
  /**
   * Resolución administrativa de retenciones expuestas.
   */
  private final ExposureResolutionService exposures;

  /** @param serviceParam casos de uso
   * @param authorizationParam validación de identidad
   * @param coursesParam permisos de cohorte
   * @param learnersParam delegación existente
   * @param administrationParam administración de la organización
   * @param exposuresParam resolución de retenciones sin usage */
  public IndividualBudgetController(IndividualBudgetService serviceParam, GoldenSetAuthorization authorizationParam,
      CourseAuthorization coursesParam, TutorGatewayAuthorization learnersParam,
      OrganizationAdministration administrationParam, ExposureResolutionService exposuresParam) {
    service = serviceParam;
    authorization = authorizationParam;
    courses = coursesParam;
    learners = learnersParam;
    administration = administrationParam;
    exposures = exposuresParam;
  }

  /** Libera una retención EXPOSED sin usage como pérdida institucional.
   * @param courseId cohorte de la operación
   * @param operationId operación económica expuesta
   * @param key clave del comando
   * @param body decisión, generación, motivo y evidencia
   * @return resolución registrada; la original en replay */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_ADMIN_WRITE,
      legacyRoles = {ADMIN_ROLE},
      sensitive = true)
  @PostMapping("/courses/{course_cohort_id}/ai-budget/exposures/{operation_id}/resolutions")
  public ExposureResolutionResponse resolveExposure(@PathVariable(COHORT_ID) String courseId,
      @PathVariable("operation_id") String operationId, @RequestHeader(IDEMPOTENCY_KEY) String key,
      @RequestBody ExposureResolutionBody body) {
    UUID course = uuid(COHORT_ID, courseId);
    UUID operation = uuid("operation_id", operationId);
    UUID command = uuid(IDEMPOTENCY_KEY, key);
    CallerIdentity actor = HumanPrincipalSupport.requireUser();
    if (body == null || !ExposureResolutionPort.INSTITUTIONAL_LOSS.equals(body.decision())) {
      throw new InvalidConsumptionParameterException("decision", "decision debe ser INSTITUTIONAL_LOSS", null);
    }
    try {
      return ExposureResolutionResponse.from(exposures.resolve(new ExposureResolutionService.Input(course,
          operation, body.expectedGeneration(), body.reason(), body.evidenceReference(), command), actor));
    } catch (EconomicFailure failure) {
      throw ExposureResolutionErrors.of(failure);
    }
  }

  /** Retenciones EXPOSED de la cohorte con lo necesario para resolverlas.
   * Misma autoridad que la resolución: ADMIN humano de la organización.
   * @param courseId cohorte
   * @param limit tamaño de página
   * @return total pendiente y las más antiguas primero */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_ADMIN_WRITE,
      legacyRoles = {ADMIN_ROLE},
      sensitive = true)
  @GetMapping("/courses/{course_cohort_id}/ai-budget/exposures")
  public ExposureListResponse listExposures(@PathVariable(COHORT_ID) String courseId,
      @RequestParam(defaultValue = "50") int limit) {
    UUID course = uuid(COHORT_ID, courseId);
    CallerIdentity actor = HumanPrincipalSupport.requireUser();
    try {
      return ExposureListResponse.from(course, exposures.pendingExposures(course, limit, actor));
    } catch (EconomicFailure failure) {
      throw ExposureResolutionErrors.of(failure);
    }
  }

  /** @param courseId cohorte
   * @return saldo propio; un GET nunca genera crédito */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.my-budget.read",
      legacyRoles = {STUDENT_ROLE},
      serviceScopes = {"llm.my-budget.read", "llm.tutor.interact"})
  @GetMapping("/me/ai-economic-balance")
  public EconomicBalanceResponse mine(@RequestParam(COHORT_ID) String courseId) {
    UUID course = uuid(COHORT_ID, courseId);
    CallerIdentity actor = authorization.isHumanCaller() ? HumanPrincipalSupport.requireUser() : learners.require();
    var snapshot = service.mine(course, actor);
    return EconomicBalanceResponse.from(course, actor.delegatedUserId(), snapshot, mode(course));
  }

  /**
   * Capacidad real de reparto en Créditos, con la autorización del GET
   * monetario.
   * @param courseId cohorte
   * @return bolsa distribuible
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/courses/{course_cohort_id}/ai-budget/credits")
  public CreditCoursePoolResponse coursePool(@PathVariable(COHORT_ID) String courseId) {
    UUID course = uuid(COHORT_ID, courseId);
    CallerIdentity actor = authorization.requirePermittedUserOrService();
    courses.requireCourseTeacher(course, actor);
    service.auditPoolRead(course, actor);
    return CreditCoursePoolResponse.from(course, service.coursePool(course), service.marketSalesEnabled(course));
  }

  /** @param courseId cohorte
   * @param studentId alumno
   * @return saldo financiero autorizado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping(STUDENT + "/balance")
  public EconomicBalanceResponse balance(@PathVariable(COHORT_ID) String courseId,
      @PathVariable(STUDENT_ID) String studentId) {
    UUID course = uuid(COHORT_ID, courseId);
    UUID student = uuid(STUDENT_ID, studentId);
    CallerIdentity actor = manager(course, false);
    var snapshot = service.balance(course, student);
    service.auditRead(course, student, actor, "AI_ECONOMIC_BALANCE_VIEWED");
    return EconomicBalanceResponse.from(course, student, snapshot, mode(course));
  }

  /** @param courseId cohorte
   * @param studentId alumno
   * @param key clave del comando
   * @param body incremento y motivo
   * @return crédito original en replay */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BUDGET_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping(STUDENT + "/top-ups")
  public BudgetCreditResponse topUp(@PathVariable(COHORT_ID) String courseId,
      @PathVariable(STUDENT_ID) String studentId, @RequestHeader(IDEMPOTENCY_KEY) String key,
      @RequestBody TopUpBody body) {
    UUID course = uuid(COHORT_ID, courseId);
    CallerIdentity actor = manager(course, true);
    var input = new IndividualBudgetService.TopUpInput(body.amountUsd(), body.reason(), uuid(IDEMPOTENCY_KEY, key));
    return BudgetCreditResponse.from(service.topUp(course, uuid(STUDENT_ID, studentId), input, actor,
        administration.holds()));
  }

  /** Recarga aditiva en Créditos.
   * @param courseId cohorte autorizada
   * @param studentId alumno destinatario
   * @param key clave de operación
   * @param body incremento positivo en Créditos
   * @return crédito confirmado sin USD */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BUDGET_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping(STUDENT + "/top-ups/credits")
  public CreditTopUpResponse topUpCredits(@PathVariable(COHORT_ID) String courseId,
      @PathVariable(STUDENT_ID) String studentId, @RequestHeader(IDEMPOTENCY_KEY) String key,
      @RequestBody CreditTopUpBody body) {
    UUID course = uuid(COHORT_ID, courseId);
    CallerIdentity actor = manager(course, true);
    var input = new IndividualBudgetService.TopUpInput(
        CreditPresentationPolicy.usdForWholeCredits(body == null ? null : body.credits()),
        body == null ? null : body.reason(), uuid(IDEMPOTENCY_KEY, key));
    return CreditTopUpResponse.from(service.topUp(course, uuid(STUDENT_ID, studentId), input, actor,
        administration.holds()));
  }

  /** Recarga incremental y atómica de los alumnos activos indicados.
   * @param courseId cohorte
   * @param key clave idempotente
   * @param body destinatarios e incremento
   * @return asientos y bolsa confirmados */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BUDGET_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping("/courses/{course_cohort_id}/ai-budget/students/bulk/top-ups/credits")
  public CreditBulkTopUpResponse topUpBulkCredits(@PathVariable(COHORT_ID) String courseId,
      @RequestHeader(IDEMPOTENCY_KEY) String key, @RequestBody CreditBulkTopUpBody body) {
    UUID course = uuid(COHORT_ID, courseId);
    CallerIdentity actor = manager(course, true);
    List<String> raw = body == null || body.studentIds() == null ? List.of() : body.studentIds();
    if (raw.size() > IndividualBudgetService.MAX_BULK_RECIPIENTS) {
      throw new InvalidConsumptionParameterException("student_ids", "student_ids admite como máximo 500 entradas", null);
    }
    var ids = raw.stream().map(id -> uuid("student_ids", id)).toList();
    var input = new IndividualBudgetService.TopUpInput(
        CreditPresentationPolicy.usdForWholeCredits(body == null ? null : body.credits()),
        body == null ? null : body.reason(), uuid(IDEMPOTENCY_KEY, key));
    return CreditBulkTopUpResponse.from(service.topUpBulk(course, ids, input, actor,
        administration.holds()), service.marketSalesEnabled(course));
  }

  /** @param courseId cohorte
   * @param studentId alumno
   * @param cursor fila anterior, opcional
   * @param limit máximo 100
   * @return página de historia, sin datos de otras cohortes */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = BUDGET_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BUDGET_READ, BACK_OFFICE_SCOPE})
  @GetMapping(STUDENT + "/credits")
  public CreditPage credits(@PathVariable(COHORT_ID) String courseId, @PathVariable(STUDENT_ID) String studentId,
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "20") int limit) {
    UUID course = uuid(COHORT_ID, courseId);
    UUID student = uuid(STUDENT_ID, studentId);
    CallerIdentity actor = manager(course, false);
    var rows = service.credits(course, student, cursor == null ? null : uuid("cursor", cursor), limit);
    service.auditRead(course, student, actor, "AI_BUDGET_CREDITS_VIEWED");
    return new CreditPage(rows.stream().map(BudgetCreditResponse::from).toList(),
        rows.size() == limit ? rows.getLast().id() : null);
  }

  private CallerIdentity manager(UUID course, boolean write) {
    if (administration.holds()) {
      return authorization.requirePermittedConsumptionActor();
    }
    return write ? courses.requireCourseEditor(course, authorization::require)
        : courses.requireCourseManager(course, authorization::require);
  }

  private String mode(UUID course) {
    var settings = service.settings();
    return settings.enforces(course) ? "ENFORCE" : settings.mode() == IndividualBudgetSettings.Mode.OBSERVE ? "OBSERVE" : "OFF";
  }

  private static UUID uuid(String field, String value) {
    try {
      return UUID.fromString(value == null ? "" : value);
    } catch (IllegalArgumentException invalid) {
      throw new InvalidConsumptionParameterException(field, field + " debe ser UUID", invalid);
    }
  }

  /** @param amountUsd incremento positivo
   * @param reason motivo obligatorio */
  public record TopUpBody(@JsonProperty("amount_usd") String amountUsd, String reason) { }

  /** @param credits incremento entero positivo, múltiplo de diez
   * @param reason motivo obligatorio */
  public record CreditTopUpBody(String credits, String reason) { }

  /**
   * @param studentIds destinatarios explícitos, repetidos se aplican una sola
   *     vez
   * @param credits incremento común
   * @param reason motivo obligatorio
   */
  public record CreditBulkTopUpBody(@JsonProperty("student_ids") List<String> studentIds,
      String credits, String reason) { }

  /** @param decision INSTITUTIONAL_LOSS, única decisión admitida
   * @param expectedGeneration generación observada de la operación
   * @param reason motivo administrativo obligatorio
   * @param evidenceReference referencia externa de la decisión */
  public record ExposureResolutionBody(String decision,
      @JsonProperty("expected_generation") Long expectedGeneration, String reason,
      @JsonProperty("evidence_reference") String evidenceReference) { }

  /** @param id resolución
   * @param operationId operación resuelta
   * @param decision decisión registrada
   * @param amounts reserva liberada, desenvuelta en el JSON
   * @param authorship autoría, desenvuelta en el JSON
   * @param replay true si la clave ya había resuelto la operación */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record ExposureResolutionResponse(UUID id, @JsonProperty("operation_id") UUID operationId, String decision,
      @JsonUnwrapped ReleasedAmounts amounts, @JsonUnwrapped ResolutionAuthorship authorship, boolean replay) {
    static ExposureResolutionResponse from(ExposureResolutionPort.Resolution resolution) {
      var who = resolution.authorship();
      return new ExposureResolutionResponse(resolution.id(), resolution.operationId(), resolution.decision(),
          new ReleasedAmounts(resolution.releasedUsd().toPlainString(),
              CreditPresentationPolicy.convert(resolution.releasedUsd(), RoundingMode.DOWN).exactCredits()),
          new ResolutionAuthorship(who.actorUserId(), who.reason(), who.evidenceReference(), who.createdAt()),
          resolution.replay());
    }
  }

  /** @param releasedUsd reserva liberada en USD
   * @param releasedCredits misma reserva en Créditos exactos */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record ReleasedAmounts(@JsonProperty("released_usd") String releasedUsd,
      @JsonProperty("released_credits") String releasedCredits) { }

  /** @param actorUserId administrador
   * @param reason motivo
   * @param evidenceReference referencia
   * @param createdAt instante de la decisión */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record ResolutionAuthorship(@JsonProperty("actor_user_id") UUID actorUserId, String reason,
      @JsonProperty("evidence_reference") String evidenceReference, @JsonProperty("created_at") Instant createdAt) { }

  /** @param items página
   * @param nextCursor última fila si puede haber otra página */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CreditPage(List<BudgetCreditResponse> items, @JsonProperty("next_cursor") UUID nextCursor) { }
}
