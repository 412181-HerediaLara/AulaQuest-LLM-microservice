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
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyProbeService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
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

  /** @param serviceParam activaciones por curso
   * @param probesParam "Probar" la key del docente
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso */
  public PersonalKeyController(PersonalKeyActivationService serviceParam, PersonalKeyProbeService probesParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.probes = probesParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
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
   * @param function uno de los valores de {@link PersonalKeyUse#wire()}
   * @param request modelo de una de mis keys personales
   * @return la activación como queda */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.write", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("/{function}")
  public Item activate(@PathVariable UUID courseId, @PathVariable String function,
      @Valid @RequestBody ActivationRequest request) {
    var use = use(function);
    var actor = GatewayUserSupport.requireHumanAccount();
    requireCanChange(courseId, use);
    return view(service.activate(courseId, use, request.modelDeploymentId(), actor.delegatedUserId()));
  }

  /**
   * "Probar": una inferencia real con mi key, que la reabre si estaba
   * suspendida.
   * @param courseId curso
   * @param function uso de mi key personal
   * @return la activación como queda; 4xx/5xx del proveedor si la prueba falla
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.write", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{function}/probe")
  public Item probe(@PathVariable UUID courseId, @PathVariable String function) {
    var use = use(function);
    var actor = GatewayUserSupport.requireHumanAccount();
    requireCanChange(courseId, use);
    return view(probes.probe(courseId, use, actor));
  }

  /** @param courseId curso
   * @param function {@code generator} (la mía) o cualquier otro uso (el del
   *     curso, sea de quien sea) */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.personal-key.write", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/{function}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deactivate(@PathVariable UUID courseId, @PathVariable String function) {
    var use = use(function);
    GatewayUserSupport.requireHumanAccount();
    var actor = requireCanChange(courseId, use);
    service.deactivate(courseId, use, actor);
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
  private UUID requireCanChange(UUID courseId, PersonalKeyUse use) {
    if (use.sharedByCourse()) {
      return courses.requireCourseEditor(courseId, authorization::require).delegatedUserId();
    }
    var actor = courses.requireCourseManager(courseId, authorization::require);
    courses.requireGenerationTeacher(courseId, actor);
    return actor.delegatedUserId();
  }

  private static Item view(PersonalKeyActivationService.Entry entry) {
    var model = entry.model() == null ? null : new ItemModel(entry.model().deploymentId(), entry.model().modelId(),
        entry.model().credentialId(), entry.model().credentialName());
    var suspension = entry.suspension();
    return new Item(entry.use().wire(), entry.owner(), entry.mine(), entry.status(), model, entry.lastFailureAt(),
        entry.updatedAt(), suspension == null ? null : suspension.reason(),
        suspension == null ? null : suspension.since(), suspension == null ? null : suspension.until());
  }

  /**
   * @param modelDeploymentId modelo de una de mis keys personales
   */
  public record ActivationRequest(@NotNull @JsonProperty("model_deployment_id") UUID modelDeploymentId) { }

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
      @JsonProperty("suspended_at") Instant suspendedAt, @JsonProperty("suspended_until") Instant suspendedUntil) { }

  /** @param modelDeploymentId modelo
   * @param modelId id del modelo en el proveedor
   * @param credentialId key personal
   * @param credentialName nombre de la key */
  public record ItemModel(@JsonProperty("model_deployment_id") UUID modelDeploymentId,
      @JsonProperty("model_id") String modelId, @JsonProperty("credential_id") UUID credentialId,
      @JsonProperty("credential_name") String credentialName) { }
}
