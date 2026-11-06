package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Switch del agente del curso (aprobado 2026-10-22): el docente decide si el
 * agente responde las menciones del canal del curso y de los foros. Lo ven los
 * docentes del curso y lo cambia quien puede editarlo. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent")
public class CourseAgentController {
  /** Habilitación del agente por curso. */
  private final AgentEnablementService enablement;
  /** Autorización base para servicios. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso. */
  private final CourseAuthorization courses;
  /** Modo de IA de la cohorte, para calcular si el agente es efectivo. */
  private final CourseAiGuard guard;

  /** @param enablementParam habilitación por curso
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso
   * @param guardParam modo de IA de la cohorte */
  public CourseAgentController(AgentEnablementService enablementParam, GoldenSetAuthorization authorizationParam,
      CourseAuthorization coursesParam, CourseAiGuard guardParam) {
    this.enablement = enablementParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
    this.guard = guardParam;
  }

  /** @param courseId curso
   * @return si el agente responde en el curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.course-agent.read", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public Setting get(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseManager(courseId, authorization::require);
    return view(enablement.setting(courseId), courseId, guard);
  }

  /** @param courseId curso
   * @param request el valor nuevo
   * @return la configuración como queda */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.course-agent.write", legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping
  public Setting put(@PathVariable UUID courseId, @Valid @RequestBody Change request) {
    GatewayUserSupport.requireHumanAccount();
    var actor = courses.requireCourseEditor(courseId, authorization::require);
    return view(enablement.change(courseId, request.enabled(), actor.delegatedUserId()), courseId, guard);
  }

  /** Si el agente se puede mencionar en el curso, para que el chat y los foros
   * lo ofrezcan solo cuando responde: con las menciones apagadas
   * ({@code llm.agent.mentions.enabled}) es siempre falso. Lo lee cualquier
   * persona: es un dato del curso que no dice quién lo cambió ni cuándo.
   * @param courseId curso
   * @return si el agente responde en el curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/availability")
  public Availability availability(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    return new Availability(enablement.mentionsEnabled(courseId) && guard.allows(courseId));
  }

  static Setting view(AgentEnablementPort.Setting setting, UUID courseId, CourseAiGuard guard) {
    boolean effective = setting.enabled() && guard.allows(courseId);
    String reason = effective ? null : (setting.enabled() ? "AI_DISABLED" : "AGENT_DISABLED");
    return new Setting(setting.enabled(), effective, reason, setting.updatedAt(), setting.updatedBy());
  }

  /** @param available si el agente responde las menciones del curso */
  public record Availability(boolean available) { }

  /** @param enabled si el agente responde en el curso */
  public record Change(@NotNull Boolean enabled) { }

  /** @param enabled si el agente responde en el curso
   * @param effective si además el curso tiene IA habilitada
   * @param reason motivo por el que no es efectivo, o {@code null}
   * @param updatedAt último cambio, ausente si nunca se cambió
   * @param updatedBy quién lo cambió */
  public record Setting(boolean enabled, boolean effective, String reason,
      @JsonProperty("updated_at") OffsetDateTime updatedAt,
      @JsonProperty("updated_by") String updatedBy) { }
}
