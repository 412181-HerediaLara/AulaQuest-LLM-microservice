package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseModelAssignmentController.AssignmentView;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseProviderCredentialController.CreateCourseCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.CredentialSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiSetupService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** "Usar en este curso" (HU 10109): una key del docente (o una nueva), el modelo
 * y las funciones del curso que lo usan, en un solo pedido que se aplica todo o
 * nada. Solo un docente activo del curso con permiso de escritura, y solo con
 * sus propias keys. */
@RestController
public class CourseAiSetupController {
  /** Aplica la key, el modelo y las funciones. */
  private final CourseAiSetupService setup;

  /** Autorización base. */
  private final GoldenSetAuthorization authorization;

  /** Docente activo del curso con escritura. */
  private final CourseAuthorization courses;

  /** @param setupParam paso único
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso */
  public CourseAiSetupController(
      CourseAiSetupService setupParam, GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.setup = setupParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso
   * @param request una key propia o una nueva, el modelo y las funciones
   * @return la key, el modelo y cómo quedó cada función */
  @PostMapping("${app.api.private-path}/courses/{courseId}/ai-setup")
  public SetupResponse apply(@PathVariable UUID courseId, @Valid @RequestBody SetupRequest request) {
    UUID teacher = GatewayUserSupport.requireHumanTeacherAccount().delegatedUserId();
    courses.requireCourseEditor(courseId, authorization::require);
    var fresh = request.newCredential() == null ? null : new CourseAiSetupService.NewKey(
        request.newCredential().providerKey(), request.newCredential().displayName(),
        request.newCredential().configuration() == null ? Map.of() : request.newCredential().configuration(),
        request.newCredential().secrets() == null ? Map.of() : request.newCredential().secrets());
    var result = setup.apply(new CourseAiSetupService.Request(courseId, teacher,
        new CourseAiSetupService.KeyChoice(request.credentialId(), fresh), request.modelId(), request.kind(),
        request.functions().stream().map(CourseModelAssignmentController::parse).toList()));
    return new SetupResponse(result.credentialId(),
        new CredentialSummaryResponse.Model(result.model().id(), result.model().modelId(), result.model().kind()),
        result.functions().stream().map(CourseModelAssignmentController::view).toList());
  }

  /** @param credentialId una de mis keys, o nulo si cargo una nueva
   * @param newCredential la key nueva, o nulo si uso una existente
   * @param modelId modelo del proveedor
   * @param kind {@code chat} o {@code embedding}; nulo lo infiere del nombre
   * @param functions funciones del curso: tutor, moderator, evaluator o embedding */
  public record SetupRequest(
      @JsonProperty("credential_id") UUID credentialId,
      @Valid @JsonProperty("new_credential") CreateCourseCredential newCredential,
      @NotBlank @JsonProperty("model_id") String modelId,
      String kind,
      @NotEmpty List<@NotBlank String> functions) { }

  /** @param credentialId la key usada
   * @param model el modelo registrado
   * @param functions cómo quedó cada función (el Evaluador queda pendiente de
   * calibración) */
  public record SetupResponse(
      @JsonProperty("credential_id") UUID credentialId,
      CredentialSummaryResponse.Model model,
      List<AssignmentView> functions) { }
}
