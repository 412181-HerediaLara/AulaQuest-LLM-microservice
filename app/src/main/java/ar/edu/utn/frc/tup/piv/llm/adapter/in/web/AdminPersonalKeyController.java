package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyActivationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El ADMIN de la organización desactiva la key personal que un docente activó
 * en un curso
  * de su organización (C3). Existe aparte porque el ADMIN no tiene {@code
  * llm.personal-key.write}. */
@RestController
@RequestMapping("${app.api.private-path}/admin/courses/{courseId}/personal-keys")
public class AdminPersonalKeyController {
  /** Largo máximo del motivo ({@code deactivation_reason}). */
  static final int REASON_MAX = 500;

  /** Activaciones por curso. */
  private final PersonalKeyActivationService service;
  /** Autorización base para servicios. */
  private final GoldenSetAuthorization authorization;
  /** Pertenencia del curso a la organización del ADMIN. */
  private final CourseAuthorization courses;

  /** @param serviceParam activaciones por curso
   * @param authorizationParam autorización base
   * @param coursesParam autorización de curso */
  public AdminPersonalKeyController(PersonalKeyActivationService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** Baja lógica con motivo; la activación se conserva y queda su evento.
   * @param courseId curso de la organización del ADMIN
   * @param function uso de la key personal
    * @param request motivo, y el docente dueño si el uso es por docente
    *   (generator)
   * @return la baja */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PostMapping("/{function}/deactivate")
  public Deactivation deactivate(@PathVariable UUID courseId, @PathVariable String function,
      @Valid @RequestBody DeactivateRequest request) {
    var use = PersonalKeyController.use(function);
    GatewayUserSupport.requireHumanAccount();
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    var done = service.adminDeactivate(courseId, use, request.ownerUserId(), actor.delegatedUserId(),
        request.reason().trim());
    return new Deactivation(done.course(), done.function(), done.owner(), false, done.deactivatedAt(),
        done.deactivatedBy(), done.reason());
  }

  /** @param reason motivo de la desactivación
    * @param ownerUserId docente dueño; solo hace falta en el generador, que es
    *   uno por docente */
  public record DeactivateRequest(@NotBlank @Size(max = REASON_MAX) String reason,
      @JsonProperty("owner_user_id") UUID ownerUserId) { }

  // La baja: curso, función, dueño de la activación, enabled (siempre false),
  // cuándo, quién (el ADMIN) y el motivo.
  public record Deactivation(@JsonProperty("course_id") UUID courseId, String function,
      @JsonProperty("owner_user_id") UUID ownerUserId, boolean enabled,
      @JsonProperty("deactivated_at") Instant deactivatedAt, @JsonProperty("deactivated_by") UUID deactivatedBy,
      @JsonProperty("deactivation_reason") String deactivationReason) { }
}
