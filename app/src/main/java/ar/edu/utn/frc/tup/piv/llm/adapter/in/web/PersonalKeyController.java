package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyProbeService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** "Tu key en este curso" (decisión del 2026-10-21, ampliada el 2026-10-24).
 * El docente activa una de sus keys personales para el generador de teóricos
 * (solo lo que genera él) o para una función del curso: el tutor, su
 * clasificador, el agente, el generador y el corrector de prácticos y el
 * corrector de abiertas. Lo demás sale siempre con la key del sistema. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/personal-keys")
public class PersonalKeyController {
  /** Permiso de cambiar la key personal. */
  private static final String WRITE_PERMISSION = "llm.personal-key.write";

  /**
   * Activaciones por curso.
   */
  private final PersonalKeyActivationService service;

  /**
   * "Probar" la key del docente.
   */
  private final PersonalKeyProbeService probes;

  /**
   * Autorización base para servicios.
   */
  private final GoldenSetAuthorization authorization;

  /**
   * Docente activo del curso.
   */
  private final CourseAuthorization courses;

  /**
   * Membresía del curso, para saber si quien desactiva es GESTOR.
   */
  private final CourseMembershipPort memberships;

  /**
   * Tamaño del índice del RAG, para estimar el reindexado.
   */
  private final RagReindexStore reindex;

  /** @param serviceParam activaciones por curso
   * @param probesParam "Probar" la key del docente
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso
   * @param membershipsParam membresía del curso
   * @param reindexParam tamaño del índice del RAG */
  public PersonalKeyController(PersonalKeyActivationService serviceParam, PersonalKeyProbeService probesParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam,
      CourseMembershipPort membershipsParam, RagReindexStore reindexParam) {
    this.reindex = reindexParam;
    this.service = serviceParam;
    this.probes = probesParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
    this.memberships = membershipsParam;
  }

  /** @param courseId curso
   * @return mi generador y los demás usos del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public Page list(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    var viewer = courses.requireCourseManager(courseId, authorization::require);
    return new Page(service.view(courseId, viewer.delegatedUserId()).stream().map(PersonalKeyController::view).toList());
  }

  /** @param courseId curso
   * @return fragmentos a reindexar al cambiar de modelo y modelo actual */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/embedding/reindex-estimate")
  public ReindexEstimate reindexEstimate(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseManager(courseId, authorization::require);
    var size = reindex.indexSize(courseId);
    return new ReindexEstimate(size.chunks(), size.currentModel());
  }

  /** @param courseId curso
   * @param function uno de los valores de {@link PersonalKeyUse#wire()}
   * @param request modelo de una de mis keys personales
   * @return la activación como queda */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/{function}")
  public Item activate(@PathVariable UUID courseId, @PathVariable String function,
      @Valid @RequestBody ActivationRequest request) {
    var use = use(function);
    var actor = GatewayUserSupport.requireHumanAccount();
    requireCanChange(courseId, use);
    var options = new PersonalKeyActivationService.Options(request.acceptTermsVersion(), request.studentCapUsd(),
        request.studentCapPeriod(), Boolean.TRUE.equals(request.replace()));
    return view(service.activate(courseId, use, request.modelDeploymentId(), actor.delegatedUserId(), options));
  }

  /** @param courseId curso
   * @param function uso de mi key personal
   * @param request tope nuevo por alumno; sin valor lo quita
   * @return la activación como queda; 403 si no es mía */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/{function}/student-cap")
  public Item updateStudentCap(@PathVariable UUID courseId, @PathVariable String function,
      @Valid @RequestBody StudentCapRequest request) {
    var use = use(function);
    GatewayUserSupport.requireHumanAccount();
    var actor = requireCanChange(courseId, use).delegatedUserId();
    return view(service.updateStudentCap(courseId, use, actor, request.studentCapUsd(), request.studentCapPeriod()));
  }

  /**
   * "Probar": una inferencia real con mi key, que la reabre si estaba
   * suspendida.
   * @param courseId curso
   * @param function uso de mi key personal
   * @return la activación como queda; 4xx/5xx del proveedor si la prueba falla
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{function}/probe")
  public Item probe(@PathVariable UUID courseId, @PathVariable String function) {
    var use = use(function);
    var actor = GatewayUserSupport.requireHumanAccount();
    requireCanChange(courseId, use);
    return view(probes.probe(courseId, use, actor));
  }

  /** @param courseId curso
   * @param function {@code generator} (la mía) o cualquier otro uso del curso:
   *     lo desactiva solo su dueño o el GESTOR del curso (403 si no) */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE_PERMISSION, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/{function}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivate(@PathVariable UUID courseId, @PathVariable String function) {
    var use = use(function);
    GatewayUserSupport.requireHumanAccount();
    var actor = requireCanChange(courseId, use);
    service.deactivate(courseId, use, actor.delegatedUserId(), () -> isCourseManager(courseId, actor));
  }

  // GESTOR activo del curso según Cursos; el ADMIN usa su propio endpoint.
  private boolean isCourseManager(UUID courseId, CallerIdentity actor) {
    return isManager(memberships.membership(courseId, actor.delegatedUserId(), actor));
  }

  static boolean isManager(CourseMembershipPort.Membership membership) {
    return membership != null && membership.isActiveCourseTeacher() && "GESTOR".equalsIgnoreCase(membership.role());
  }

  // Un valor que no es un uso se rechaza con la lista de los que sí lo son.
  static PersonalKeyUse use(String function) {
    try {
      return PersonalKeyUse.parse(function);
    } catch (IllegalArgumentException unknown) {
      throw CatalogCodes.unprocessable(unknown.getMessage(), "function", CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("allowed", Arrays.stream(PersonalKeyUse.values()).map(PersonalKeyUse::wire).toList()), unknown);
    }
  }

  // El generador es de cada docente que genera; los demás usos son del curso
  // (uno por curso), así que cambiarlos exige escritura en el curso.
  private CallerIdentity requireCanChange(UUID courseId, PersonalKeyUse use) {
    if (use.sharedByCourse()) {
      return courses.requireCourseEditor(courseId, authorization::require);
    }
    var actor = courses.requireCourseManager(courseId, authorization::require);
    courses.requireGenerationTeacher(courseId, actor);
    return actor;
  }

  private static Item view(PersonalKeyActivationService.Entry entry) {
    var model = entry.model() == null ? null : new ItemModel(entry.model().deploymentId(), entry.model().modelId(),
        entry.model().credentialId(), entry.model().credentialName());
    var suspension = entry.suspension();
    var settings = entry.settings();
    return new Item(entry.use().wire(), entry.owner(), entry.mine(), entry.status(), model, entry.lastFailureAt(),
        entry.updatedAt(), suspension == null ? null : suspension.reason(),
        suspension == null ? null : suspension.since(), suspension == null ? null : suspension.until(),
        settings == null ? null : settings.studentCapUsd(), settings == null ? null : settings.studentCapPeriod(),
        settings == null ? null : settings.termsVersion(), settings == null ? null : settings.termsAcceptedAt(),
        entry.allowed());
  }

  /**
   * @param modelDeploymentId modelo de una de mis keys personales
   * @param acceptTermsVersion versión vigente de los términos que acepto
   * @param studentCapUsd tope por alumno en USD, opcional
   * @param studentCapPeriod MONTH, WEEK o COURSE; obligatorio con el tope
   * @param replace confirma reemplazar la activación vigente de otro docente
   */
  public record ActivationRequest(@NotNull @JsonProperty("model_deployment_id") UUID modelDeploymentId,
      @JsonProperty("accept_terms_version") String acceptTermsVersion,
      @JsonProperty("student_cap_usd") BigDecimal studentCapUsd,
      @JsonProperty("student_cap_period") String studentCapPeriod, Boolean replace) { }

  /**
   * @param studentCapUsd tope por alumno en USD; nulo lo quita
   * @param studentCapPeriod MONTH, WEEK o COURSE
   */
  public record StudentCapRequest(@JsonProperty("student_cap_usd") BigDecimal studentCapUsd,
      @JsonProperty("student_cap_period") String studentCapPeriod) { }

  /**
   * @param items activaciones visibles para quien mira
   */
  public record Page(List<Item> items) { }

  // Una activación: el uso (generator, tutor, moderator...), quién la activó,
  // si
  // es de quien mira, ACTIVE o UNAVAILABLE, y solo para su dueño el modelo y la
  // última falla.
  public record Item(String function, @JsonProperty("owner_user_id") UUID ownerUserId, boolean mine, String status,
      ItemModel model, @JsonProperty("last_failure_at") Instant lastFailureAt,
      @JsonProperty("updated_at") Instant updatedAt, @JsonProperty("suspended_reason") String suspendedReason,
      @JsonProperty("suspended_at") Instant suspendedAt, @JsonProperty("suspended_until") Instant suspendedUntil,
      @JsonProperty("student_cap_usd") BigDecimal studentCapUsd,
      @JsonProperty("student_cap_period") String studentCapPeriod,
      @JsonProperty("terms_version") String termsVersion,
      @JsonProperty("terms_accepted_at") Instant termsAcceptedAt,
      @JsonProperty("allowed") @JsonInclude(JsonInclude.Include.NON_NULL) Boolean allowed) { }

  /** @param chunksToReindex fragmentos de los documentos activos del curso
   * @param currentModel modelo vigente del índice, o {@code null} */
  public record ReindexEstimate(@JsonProperty("chunks_to_reindex") long chunksToReindex,
      @JsonProperty("current_model") String currentModel) { }

  /** @param modelDeploymentId modelo
   * @param modelId id del modelo en el proveedor
   * @param credentialId key personal
   * @param credentialName nombre de la key */
  public record ItemModel(@JsonProperty("model_deployment_id") UUID modelDeploymentId,
      @JsonProperty("model_id") String modelId, @JsonProperty("credential_id") UUID credentialId,
      @JsonProperty("credential_name") String credentialName) { }
}
