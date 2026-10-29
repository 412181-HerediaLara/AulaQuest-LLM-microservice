package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.ChallengeOverlayVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.EffectiveDimensionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.OverlayInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeRubricOverlayService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** CRUD y publicación de overlays de rúbrica por desafío. */
@RestController
@RequestMapping(
    "${app.api.private-path}/courses/{courseId}/challenges/{challengeId}/rubric-overlay")
public class ChallengeRubricOverlayController {

  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_RUBRIC_WRITE = "llm.rubric.write";
  /** Longitud máxima aceptada para el nombre de un overlay. */
  private static final int MAX_NAME_LENGTH = 160;

  /** Orquesta el ciclo de vida de los overlays de rúbrica por desafío. */
  private final ChallengeRubricOverlayService overlayService;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** @param overlayServiceParam servicio de overlays de rúbrica por desafío.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public ChallengeRubricOverlayController(
      ChallengeRubricOverlayService overlayServiceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.overlayService = overlayServiceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** Lista las versiones de overlay de rúbrica de un desafío.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío a consultar.
   * @return página con las versiones del overlay. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public ChallengeOverlayPage list(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId) {
    authorize(courseId);
    return new ChallengeOverlayPage(
        overlayService.listByChallenge(courseId, challengeId).stream()
            .map(ChallengeOverlayVersionResponse::from)
            .toList());
  }

  /** Obtiene una versión puntual del overlay de rúbrica de un desafío.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a consultar.
   * @return la versión solicitada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/{versionId}")
  public ChallengeOverlayVersionResponse get(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId) {
    authorize(courseId);
    return ChallengeOverlayVersionResponse.from(
        overlayService.get(courseId, challengeId, versionId));
  }

  /** Crea un borrador de overlay para el desafío, a partir de una versión.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que se asocia el overlay.
   * @param input nombre y versión base del overlay.
   * @return 201 Created con la versión de overlay creada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping
  public ResponseEntity<ChallengeOverlayVersionResponse> create(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @Valid @RequestBody CreateOverlayRequest input) {
    var actor = authorizeMutation(courseId);
    var created =
        overlayService.createDraft(
            new ChallengeRubricOverlayService.CreateDraftRequest(
                courseId, challengeId, input.name(), input.baselineVersionId(), actor));
    return ResponseEntity.created(
            java.net.URI.create(
                "/api/llm/courses/"
                    + courseId
                    + "/challenges/"
                    + challengeId
                    + "/rubric-overlay/"
                    + created.id()))
        .body(ChallengeOverlayVersionResponse.from(created));
  }

  /** @param name nombre del nuevo overlay.
   * @param baselineVersionId versión de rúbrica sobre la que se basa */
  public record CreateOverlayRequest(
      @NotBlank @Size(max = MAX_NAME_LENGTH) String name,
      @NotNull @JsonProperty("baseline_version_id") UUID baselineVersionId) { }

  /**
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión a guardar.
   * @param revision revisión esperada del overlay.
   * @param input contenido del overlay.
   * @return la versión guardada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/{versionId}")
  public ChallengeOverlayVersionResponse autosave(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId,
      @RequestHeader("If-Match") long revision,
      @Valid @RequestBody OverlayInputRequest input) {
    authorizeMutation(courseId);
    return ChallengeOverlayVersionResponse.from(
        overlayService.autosave(
            new ChallengeRubricOverlayService.AutosaveRequest(
                courseId, challengeId, versionId, revision, input.toCommand())));
  }

  /** Publica una versión de overlay, dejándola como la vigente del desafío.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a publicar.
   * @return 204 No Content. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<Void> publish(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId) {
    var actor = authorizeMutation(courseId);
    overlayService.publish(courseId, challengeId, versionId, actor);
    return ResponseEntity.noContent().build();
  }

  /** Crea un nuevo borrador de overlay a partir de una versión publicada.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión publicada de la que se parte.
   * @return 201 Created con el nuevo borrador. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<ChallengeOverlayVersionResponse> createNextVersion(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId) {
    var actor = authorizeMutation(courseId);
    var created = overlayService.createNextVersion(courseId, challengeId, versionId, actor);
    return ResponseEntity.created(
            java.net.URI.create(
                "/api/llm/courses/"
                    + courseId
                    + "/challenges/"
                    + challengeId
                    + "/rubric-overlay/"
                    + created.id()))
        .body(ChallengeOverlayVersionResponse.from(created));
  }

  /** Resuelve el perfil de rúbrica efectivo (overlay + rúbrica base).
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a resolver.
   * @return las dimensiones efectivas resultantes. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/{versionId}/effective")
  public EffectiveProfileResponse effective(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId) {
    authorize(courseId);
    return new EffectiveProfileResponse(
        overlayService.getEffectiveProfile(courseId, challengeId, versionId).stream()
            .map(EffectiveDimensionResponse::from)
            .toList());
  }

  private CallerIdentity authorize(UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseTeacher(courseId, actor);
    return actor;
  }

  private CallerIdentity authorizeMutation(UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  public record ChallengeOverlayPage(List<ChallengeOverlayVersionResponse> items) { }

  public record EffectiveProfileResponse(List<EffectiveDimensionResponse> dimensions) { }
}
