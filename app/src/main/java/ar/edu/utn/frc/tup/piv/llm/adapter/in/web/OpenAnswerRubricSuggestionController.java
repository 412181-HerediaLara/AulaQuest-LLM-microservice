package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer.RubricSuggestionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer.RubricSuggestionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.RubricSuggestionService;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Asistente de rúbricas del corrector para el editor de preguntas (L5).
 * Apagado salvo {@code llm.open-answer.enabled=true}: sin la propiedad la
 * ruta responde 404. */
@RestController
@OpenAnswerCorrectionEnabled
@RequestMapping("${app.api.private-path}/v1/courses/{courseCohortId}/open-answer-rubric-suggestions")
public class OpenAnswerRubricSuggestionController {

  /** Caso de uso de la sugerencia. */
  private final RubricSuggestionService service;

  /** Permiso de edición del docente en el curso. */
  private final CourseAuthorization courses;

  /** @param serviceParam caso de uso de la sugerencia
   * @param coursesParam permiso de edición del docente en el curso */
  public OpenAnswerRubricSuggestionController(RubricSuggestionService serviceParam,
      CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.courses = coursesParam;
  }

  /** Sugiere una rúbrica a un docente del curso con permiso de edición.
   * @param courseCohortId curso de la pregunta
   * @param body textos del docente
   * @return la rúbrica sugerida, solo para el docente */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping
  public RubricSuggestionResponse suggest(@PathVariable UUID courseCohortId,
      @RequestBody RubricSuggestionRequest body) {
    CallerIdentity actor = HumanPrincipalSupport.requireUser();
    courses.requireCourseMutation(courseCohortId, actor);
    return RubricSuggestionResponse.from(service.suggest(courseCohortId, body.toCommand(), actor));
  }
}
