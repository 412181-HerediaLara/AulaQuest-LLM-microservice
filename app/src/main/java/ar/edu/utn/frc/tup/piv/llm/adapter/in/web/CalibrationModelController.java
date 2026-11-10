package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationModelChoicesService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Modelos con los que el docente puede lanzar la calibración de su curso. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibration-models")
public class CalibrationModelController {
  /** Modelos elegibles y el que rige por defecto. */
  private final CalibrationModelChoicesService choices;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param choicesParam modelos elegibles
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam docente del curso */
  public CalibrationModelController(CalibrationModelChoicesService choicesParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam) {
    this.choices = choicesParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** @param courseId curso
   * @return los candidatos vigentes y el modelo que rige si no se elige uno */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public ModelPage list(@PathVariable UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    var found = choices.choices(courseId, actor.delegatedUserId());
    if (found == null) {
      return new ModelPage(null, List.of());
    }
    return new ModelPage(found.defaultDeploymentId(), found.items().stream().map(ModelItem::from).toList());
  }

  /** @param defaultDeploymentId modelo que rige sin elección, o null
   * @param items modelo del curso, evaluador en uso y candidatos, sin repetidos */
  public record ModelPage(@JsonProperty("default_deployment_id") UUID defaultDeploymentId, List<ModelItem> items) { }

  /** @param id modelo desplegado
   * @param providerKey proveedor
   * @param credentialName nombre de la credencial
   * @param modelId modelo en el proveedor
   * @param candidateSlot lugar entre los candidatos, o null
   * @param source por qué se ofrece */
  public record ModelItem(UUID id, @JsonProperty("provider_key") String providerKey,
      @JsonProperty("credential_name") String credentialName, @JsonProperty("model_id") String modelId,
      @JsonProperty("candidate_slot") Integer candidateSlot,
      @JsonProperty("source") CalibrationModelChoicesService.Source source) {

    static ModelItem from(CalibrationModelChoicesService.Model model) {
      return new ModelItem(model.id(), model.providerKey(), model.credentialName(), model.modelId(),
          model.candidateSlot(), model.source());
    }
  }
}
