package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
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

  /** @param enablementParam habilitación por curso
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso */
  public CourseAgentController(AgentEnablementService enablementParam, GoldenSetAuthorization authorizationParam,
      CourseAuthorization coursesParam) {
    this.enablement = enablementParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso
   * @return si el agente responde en el curso */
  @GetMapping
  public Setting get(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanTeacherAccount();
    courses.requireCourseManager(courseId, authorization::require);
    return view(enablement.setting(courseId));
  }

  /** @param courseId curso
   * @param request el valor nuevo
   * @return la configuración como queda */
  @PutMapping
  public Setting put(@PathVariable UUID courseId, @Valid @RequestBody Change request) {
    GatewayUserSupport.requireHumanTeacherAccount();
    var actor = courses.requireCourseEditor(courseId, authorization::require);
    return view(enablement.change(courseId, request.enabled(), actor.delegatedUserId()));
  }

  private static Setting view(AgentEnablementPort.Setting setting) {
    return new Setting(setting.enabled(), setting.updatedAt(), setting.updatedBy());
  }

  /** @param enabled si el agente responde en el curso */
  public record Change(@NotNull Boolean enabled) { }

  /** @param enabled si el agente responde en el curso
   * @param updatedAt último cambio, ausente si nunca se cambió
   * @param updatedBy quién lo cambió */
  public record Setting(boolean enabled, @JsonProperty("updated_at") OffsetDateTime updatedAt,
      @JsonProperty("updated_by") String updatedBy) { }
}
