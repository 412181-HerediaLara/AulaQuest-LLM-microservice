package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Consulta y edición de las skills de evaluador habilitadas por curso. */
@RestController
@RequestMapping("/api/llm")
public class EvaluatorSkillsController {

  /** Catálogo de skills del evaluador y su activación por curso. */
  private final EvaluatorSkillRepository repository;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param repositoryParam repositorio de skills del evaluador.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public EvaluatorSkillsController(
      EvaluatorSkillRepository repositoryParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.repository = repositoryParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Lista el catálogo completo de skills disponibles para el evaluador.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el catálogo de skills, con si están habilitadas por defecto. */
  @GetMapping("/evaluator-skills")
  public List<EvaluatorSkillResponse> listCatalog(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return repository.listCatalog().stream()
        .map(
            s ->
                new EvaluatorSkillResponse(
                    s.skillKey(), s.name(), s.description(), s.toolType(), s.enabledByDefault()))
        .toList();
  }

  /** Lista las skills del evaluador con su estado de activación en el curso.
   * @param courseId curso a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return skills del curso, con si están activas. */
  @GetMapping("/courses/{courseId}/evaluator-skills")
  public List<EvaluatorSkillResponse> listCourseSkills(
      @PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return repository.findCourseSkills(courseId).stream()
        .map(
            s ->
                new EvaluatorSkillResponse(
                    s.skillKey(), s.name(), s.description(), s.toolType(), s.isActive()))
        .toList();
  }

  /** Reemplaza el conjunto de skills activas del evaluador para el curso.
   * @param courseId curso a actualizar.
   * @param request claves de las skills que deben quedar activas.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el estado actualizado de las skills del curso.
   * @throws UnknownSkillKeyException si alguna clave de skill no existe */
  @PutMapping("/courses/{courseId}/evaluator-skills")
  public List<EvaluatorSkillResponse> updateCourseSkills(
      @PathVariable UUID courseId,
      @RequestBody UpdateCourseSkillsRequest request,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    List<String> activeKeys =
        request != null && request.activeSkillKeys() != null
            ? request.activeSkillKeys()
            : List.of();

    if (!repository.allKeysExist(activeKeys)) {
      throw new UnknownSkillKeyException(
          "UNKNOWN_SKILL_KEY: Una o más skills especificadas no existen en el catálogo");
    }

    repository.updateCourseSkills(courseId, activeKeys);

    return repository.findCourseSkills(courseId).stream()
        .map(
            s ->
                new EvaluatorSkillResponse(
                    s.skillKey(), s.name(), s.description(), s.toolType(), s.isActive()))
        .toList();
  }

  private CallerIdentity authorize(UUID courseId, MultiValueMap<String, String> headers) {
    CallerIdentity actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return actor;
  }

  /** @param skillKey clave única de la skill.
   * @param name nombre visible de la skill.
   * @param description descripción de la skill.
   * @param toolType tipo de herramienta que implementa la skill.
   * @param isActive si la skill está activa (habilitada por defecto */
  public record EvaluatorSkillResponse(
      String skillKey, String name, String description, String toolType, boolean isActive) { }

  /** @param activeSkillKeys claves de las skills que deben quedar activas */
  public record UpdateCourseSkillsRequest(List<String> activeSkillKeys) { }

  /** Se lanza cuando se referencia una clave de skill que no existe en el
   * catálogo. */
  public static class UnknownSkillKeyException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** @param message detalle del error, expuesto en la respuesta 422. */
    public UnknownSkillKeyException(String message) {
      super(message);
    }
  }
}
