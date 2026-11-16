package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository.EvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillsService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consulta y edición de las skills de evaluador habilitadas por curso.
 */
@RestController
@RequestMapping("${app.api.private-path}")
public class EvaluatorSkillsController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";


  /**
   * Authorization rule for these endpoints.
   */
  private static final String AUTHZ_PERMISSION_LLM_SKILL_READ = "llm.skill.read";
  /**
   * Authorization rule for these endpoints.
   */
  private static final String AUTHZ_PERMISSION_LLM_SKILL_WRITE = "llm.skill.write";

  /**
   * Catálogo de skills del evaluador y su activación por curso.
   */
  private final EvaluatorSkillCatalogRepository repository;

  /**
   * Cambia las skills activas y expira la calibración del curso si cambian.
   */
  private final EvaluatorSkillsService skillsService;

  /**
   * Resuelve la identidad del llamador a partir de las cabeceras.
   */
  private final GoldenSetAuthorization authorization;

  /**
   * Verifica el rol docente de llamadores máquina.
   */
  private final CourseAuthorization courseAuthorization;

  /**
   * Política compartida para las operaciones del docente humano.
   */
  private final CalibrationResourceAuthorization resourceAuthorization;

  /** Constructor único con política de membresía compartida.
   * @param repositoryParam repositorio de skills del evaluador.
   * @param skillsServiceParam cambio de skills con expiración de calibración.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam resolución de membresía en Courses.
   * @param resourceAuthorizationParam política compartida de membresía. */
  public EvaluatorSkillsController(
      EvaluatorSkillCatalogRepository repositoryParam,
      EvaluatorSkillsService skillsServiceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      CalibrationResourceAuthorization resourceAuthorizationParam) {
    this.repository = Objects.requireNonNull(repositoryParam);
    this.skillsService = Objects.requireNonNull(skillsServiceParam);
    this.authorization = Objects.requireNonNull(authorizationParam);
    this.courseAuthorization = Objects.requireNonNull(courseAuthorizationParam);
    this.resourceAuthorization = Objects.requireNonNull(resourceAuthorizationParam);
  }

  /** Lista el catálogo completo de skills disponibles para el evaluador.
   * @return el catálogo de skills, con si están habilitadas por defecto. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/evaluator-skills")
  public List<EvaluatorSkillResponse> listCatalog() {
    if (authorization.isHumanCaller()) {
      return listCatalog(null);
    }
    authorization.require();
    return repository.listCatalog().stream()
        .map(
            s ->
                new EvaluatorSkillResponse(
                    s.skillKey(), s.name(), s.description(), s.toolType(), false))
        .toList();
  }

  /** Lista el catálogo de skills visibles para el docente humano que llama,
   * con filtro opcional por etiqueta.
   * @param tag etiqueta de filtro; {@code null} lista todo lo visible.
   * @return el catálogo de skills visibles. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping(value = "/evaluator-skills", params = "tag")
  public List<EvaluatorSkillResponse> listCatalog(
      @RequestParam(name = "tag", required = false) String tag) {
    CallerIdentity actor = authorization.requirePermittedUser();
    UUID userId = actor.delegatedUserId();
    var skills = repository.listCatalog(userId, tag);
    if (skills.isEmpty() && tag == null) {
      skills = repository.listCatalog();
    }
    return skills.stream()
        .map(s -> toResponse(s, false, userId))
        .toList();
  }

  /** Obtiene el contenido completo de una skill bajo demanda (D-44).
   * @param skillKey clave de la skill.
   * @return el contenido e instrucciones de sistema. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/evaluator-skills/{skillKey}/content")
  public SkillContentResponse getSkillContent(@PathVariable String skillKey) {
    CallerIdentity actor = authorization.requirePermittedUser();
    EvaluatorSkill skill = repository.findByKey(skillKey)
        .orElseThrow(
            () -> LlmErrorCode.NOT_FOUND.exception("Skill no encontrada", Map.of("skillKey", skillKey)));

    String instruction = repository.getSystemInstruction(skillKey, actor.delegatedUserId())
        .orElseThrow(
            () ->
                LlmErrorCode.FORBIDDEN.exception(
                    "No autorizado a ver esta skill", Map.of("skillKey", skillKey)));

    return new SkillContentResponse(
        skill.skillKey(),
        skill.name(),
        instruction,
        skill.version(),
        skill.contentHash());
  }

  /** Clona una skill pública de otro docente como una nueva skill privada
   * propia (D-120, D-121).
   * @param skillKey clave de la skill a clonar.
   * @param request datos de la nueva skill clonada.
   * @return la skill creada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/evaluator-skills/{skillKey}/clones")
  @ResponseStatus(HttpStatus.CREATED)
  public EvaluatorSkillResponse cloneSkill(
      @PathVariable String skillKey,
      @RequestBody CloneSkillRequest request) {
    CallerIdentity actor = authorization.requirePermittedUser();
    if (request == null || request.newSkillKey() == null || request.newSkillKey().isBlank()) {
      throw new CodedException(
          LlmErrorCode.VALIDATION_ERROR.code(),
          "La nueva clave de skill es obligatoria",
          Map.of(),
          List.of(ProblemDetailsFactory.validationError("newSkillKey", LlmErrorCode.VALIDATION_REQUIRED)),
          null)
          .withHttpStatus(HttpStatus.UNPROCESSABLE_ENTITY.value());
    }
    EvaluatorSkill cloned = repository.cloneSkill(
        skillKey,
        request.newSkillKey().trim(),
        request.newName(),
        actor.delegatedUserId());

    return toResponse(cloned, false, actor.delegatedUserId());
  }

  /** Lista las skills marcadas como favoritas por el usuario (D-06, D-135).
   * @return lista de favoritos. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/evaluator-skills/favorites")
  public List<SkillFavoriteResponse> listFavorites() {
    CallerIdentity actor = authorization.requirePermittedUser();
    return repository.findFavorites(actor.delegatedUserId()).stream()
        .map(view -> new SkillFavoriteResponse(view.userId(), view.skillKey(), view.version(),
            view.name(), view.description(), view.currentSkillVersion(), view.isVersionMatching(),
            view.isAvailable()))
        .toList();
  }

  /** Marca una skill como favorita para el usuario actual fijada a la versión
   * vigente (D-06).
   * @param skillKey clave de la skill. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/evaluator-skills/{skillKey}/favorite")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void addFavorite(@PathVariable String skillKey) {
    CallerIdentity actor = authorization.requirePermittedUser();
    EvaluatorSkill skill = repository.findByKey(skillKey)
        .orElseThrow(
            () -> LlmErrorCode.NOT_FOUND.exception("Skill no encontrada", Map.of("skillKey", skillKey)));
    repository.addFavorite(actor.delegatedUserId(), skillKey, skill.version());
  }

  /** Quita una skill de los favoritos del usuario actual.
   * @param skillKey clave de la skill. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/evaluator-skills/{skillKey}/favorite")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeFavorite(@PathVariable String skillKey) {
    CallerIdentity actor = authorization.requirePermittedUser();
    repository.removeFavorite(actor.delegatedUserId(), skillKey);
  }

  /**
   * Lista las etiquetas disponibles en el catálogo para el usuario (D-125,
   * D-126).
   * @return lista de etiquetas.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/evaluator-skills/tags")
  public List<String> listTags() {
    CallerIdentity actor = authorization.requirePermittedUser();
    return repository.listAvailableTags(actor.delegatedUserId());
  }

  /** Lista las skills del evaluador con su estado de activación en el curso.
   * @param courseId curso a consultar.
   * @return skills del curso, con si están activas. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/courses/{courseId}/evaluator-skills")
  public List<EvaluatorSkillResponse> listCourseSkills(
      @PathVariable UUID courseId) {
    if (authorization.isHumanCaller()) {
      return listCourseSkillsAsHuman(courseId);
    }
    authorize(courseId);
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
   * @return el estado actualizado de las skills del curso.
   * @throws UnknownSkillKeyException si alguna clave de skill no existe */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_SKILL_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/courses/{courseId}/evaluator-skills")
  public ResponseEntity<List<EvaluatorSkillResponse>> updateCourseSkills(
      @PathVariable UUID courseId,
      @RequestBody UpdateCourseSkillsRequest request) {
    if (authorization.isHumanCaller()) {
      return updateCourseSkillsAsHuman(courseId, request);
    }
    authorize(courseId);
    List<String> activeKeys =
        request != null && request.activeSkillKeys() != null
            ? request.activeSkillKeys()
            : List.of();

    if (!repository.allKeysExist(activeKeys, null)) {
      throw new UnknownSkillKeyException(
          "UNKNOWN_SKILL_KEY: Una o más skills especificadas no existen en el catálogo");
    }

    var change = skillsService.replaceCourseSkills(courseId, activeKeys);

    List<EvaluatorSkillResponse> body = repository.findCourseSkills(courseId).stream()
        .map(
            s ->
                new EvaluatorSkillResponse(
                    s.skillKey(), s.name(), s.description(), s.toolType(), s.isActive()))
        .toList();
    return withRecalibrationNotice(body, change);
  }

  /** El cuerpo sigue siendo la lista de skills (contrato v1); el aviso de que la
   * calibración vigente debe recalibrarse viaja en el encabezado
   * {@value #RECALIBRATION_HEADER}.
   * @param body lista de skills del curso
   * @param change resultado del cambio de skills
   * @return la respuesta con el aviso si hace falta recalibrar */
  private static ResponseEntity<List<EvaluatorSkillResponse>> withRecalibrationNotice(
      List<EvaluatorSkillResponse> body, EvaluatorSkillsService.SkillsChange change) {
    var builder = ResponseEntity.ok();
    if (change.recalibrationRequired()) {
      builder.header(RECALIBRATION_HEADER, "true");
    }
    return builder.body(body);
  }

  /** Encabezado que avisa que la calibración vigente del curso debe recalibrarse. */
  static final String RECALIBRATION_HEADER = "X-Recalibration-Required";

  private CallerIdentity authorize(UUID courseId) {
    CallerIdentity actor = authorization.require();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return actor;
  }

  private List<EvaluatorSkillResponse> listCourseSkillsAsHuman(UUID courseId) {
    CallerIdentity actor = authorizeHuman(courseId);
    UUID userId = actor.delegatedUserId();
    return repository.findCourseSkills(courseId).stream()
        .map(s -> toCourseResponse(s, userId))
        .toList();
  }

  private ResponseEntity<List<EvaluatorSkillResponse>> updateCourseSkillsAsHuman(
      UUID courseId, UpdateCourseSkillsRequest request) {
    CallerIdentity actor = authorizeHumanMutation(courseId);
    UUID userId = actor.delegatedUserId();
    List<String> activeKeys =
        request != null && request.activeSkillKeys() != null
            ? request.activeSkillKeys()
            : List.of();

    if (!repository.allKeysExist(activeKeys, userId)) {
      throw new UnknownSkillKeyException(
          "UNKNOWN_SKILL_KEY: Una o más skills especificadas no existen en el catálogo");
    }

    var change = skillsService.replaceCourseSkills(courseId, activeKeys, userId);

    List<EvaluatorSkillResponse> body = repository.findCourseSkills(courseId).stream()
        .map(s -> toCourseResponse(s, userId))
        .toList();
    return withRecalibrationNotice(body, change);
  }

  private EvaluatorSkillResponse toCourseResponse(
      EvaluatorSkillCatalogRepository.CourseSkillView s, UUID userId) {
    return new EvaluatorSkillResponse(
        s.skillKey(),
        s.name(),
        s.description(),
        s.toolType(),
        s.isActive(),
        s.authorId(),
        s.version(),
        s.visibility(),
        s.state(),
        s.publishedAt(),
        s.contentHash(),
        s.executionOrder(),
        repository.findTags(s.skillKey()),
        repository.isFavorite(userId, s.skillKey()));
  }

  private EvaluatorSkillResponse toResponse(EvaluatorSkill s, boolean isActive, UUID userId) {
    return new EvaluatorSkillResponse(
        s.skillKey(),
        s.name(),
        s.description(),
        s.toolType(),
        isActive,
        s.authorId(),
        s.version(),
        s.visibility(),
        s.state(),
        s.publishedAt(),
        s.contentHash(),
        s.executionOrder(),
        repository.findTags(s.skillKey()),
        repository.isFavorite(userId, s.skillKey()));
  }

  private CallerIdentity authorizeHuman(UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    resourceAuthorization.requireCourseTeacher(courseId, actor);
    return actor;
  }

  private CallerIdentity authorizeHumanMutation(UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    resourceAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  /* Proyección HTTP de una skill de evaluador con su estado y metadatos. */
  public record EvaluatorSkillResponse(
      @JsonProperty("skill_key") String skillKey, String name, String description,
      @JsonProperty("tool_type") String toolType, @JsonProperty("is_active") boolean isActive,
      @JsonProperty("author_id") UUID authorId,
      int version,
      String visibility,
      String state,
      @JsonProperty("published_at") Instant publishedAt,
      @JsonProperty("content_hash") String contentHash,
      @JsonProperty("execution_order") int executionOrder,
      List<String> tags,
      @JsonProperty("is_favorite") boolean isFavorite) {

    /** Constructor de compatibilidad con los campos mínimos (cinco argumentos).
     * @param paramSkillKey clave de la skill.
     * @param paramName nombre visible.
     * @param paramDescription descripción.
     * @param paramToolType tipo de herramienta.
     * @param paramIsActive si está activa. */
    public EvaluatorSkillResponse(
        String paramSkillKey, String paramName, String paramDescription, String paramToolType,
        boolean paramIsActive) {
      this(
          paramSkillKey,
          paramName,
          paramDescription,
          paramToolType,
          paramIsActive,
          null,
          1,
          "PUBLIC",
          "AVAILABLE",
          Instant.now(),
          "",
          0,
          List.of(),
          false);
    }
  }

  /**
   * @param activeSkillKeys claves de las skills que deben quedar activas
   */
  public record UpdateCourseSkillsRequest(
      @JsonProperty("active_skill_keys") List<String> activeSkillKeys) { }

  /** Solicitud para clonar una skill.
   * @param newSkillKey clave única para la copia.
   * @param newName nombre para la copia. */
  public record CloneSkillRequest(
      @JsonProperty("new_skill_key") String newSkillKey,
      @JsonProperty("new_name") String newName) { }

  /** Respuesta con el contenido completo bajo demanda de una skill (D-44).
   * @param skillKey clave de la skill.
   * @param name nombre de la skill.
   * @param systemInstruction instrucciones completas de la skill.
   * @param version versión actual.
   * @param contentHash hash sha256. */
  public record SkillContentResponse(
      @JsonProperty("skill_key") String skillKey,
      String name,
      @JsonProperty("system_instruction") String systemInstruction,
      int version,
      @JsonProperty("content_hash") String contentHash) { }

  /* HTTP response for a user's pinned skill favorite. */
  public record SkillFavoriteResponse(
      @JsonProperty("user_id") UUID userId,
      @JsonProperty("skill_key") String skillKey,
      int version,
      String name,
      String description,
      @JsonProperty("current_skill_version") int currentSkillVersion,
      @JsonProperty("is_version_matching") boolean isVersionMatching,
      @JsonProperty("is_available") boolean isAvailable) { }

  /** Se lanza cuando se referencia una clave de skill que no existe en el
   * catálogo. */
  public static class UnknownSkillKeyException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * @param message detalle del error, expuesto en la respuesta 422.
     */
    public UnknownSkillKeyException(String message) {
      super(message);
    }
  }
}
