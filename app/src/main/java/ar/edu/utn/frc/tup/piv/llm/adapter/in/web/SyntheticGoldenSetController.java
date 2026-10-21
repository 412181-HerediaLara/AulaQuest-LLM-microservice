package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.SyntheticProposalResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.SyntheticGoldenSetProposalService;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Generación de casos sintéticos de golden-set a partir de conversaciones reales. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/synthetic-golden-set-cases")
public class SyntheticGoldenSetController {
  /** Genera propuestas de casos sintéticos de golden set con el modelo
   * evaluador. */
  private final SyntheticGoldenSetProposalService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param serviceParam servicio de propuestas sintéticas de golden set.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public SyntheticGoldenSetController(
      SyntheticGoldenSetProposalService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Genera propuestas de casos sintéticos de golden set para el curso.
   * @param courseId curso propietario del golden set.
   * @param request cantidad de casos a proponer (2 si no se especifica)
   * @return 202 Accepted con el resultado de la propuesta. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission("llm.golden-set.write")
  @PostMapping
  public ResponseEntity<SyntheticProposalResponse> propose(
      @PathVariable UUID courseId,
      @RequestBody(required = false) ProposeRequest request) {
    var actor = authorization.requireHumanTeacherOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    int count = request != null && request.count() != null ? request.count() : 2;
    var result = service.propose(courseId, count);
    return ResponseEntity.accepted().body(SyntheticProposalResponse.from(result));
  }

  /** @param count cantidad de casos sintéticos a proponer, o {@code null} */
  public record ProposeRequest(Integer count) { }
}
