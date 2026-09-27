package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeRubricOverlayService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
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
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las versiones del overlay. */
  @GetMapping
  public ChallengeOverlayPage list(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return new ChallengeOverlayPage(overlayService.listByChallenge(courseId, challengeId));
  }

  /** Obtiene una versión puntual del overlay de rúbrica de un desafío.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la versión solicitada. */
  @GetMapping("/{versionId}")
  public ChallengeRubricOverlayService.ChallengeOverlayVersion get(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return overlayService.get(courseId, challengeId, versionId);
  }

  /** Crea un borrador de overlay para el desafío, a partir de una versión.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que se asocia el overlay.
   * @param input nombre y versión base del overlay.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con la versión de overlay creada. */
  @PostMapping
  public ResponseEntity<ChallengeRubricOverlayService.ChallengeOverlayVersion> create(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @Valid @RequestBody CreateOverlayRequest input,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorize(courseId, headers);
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
        .body(created);
  }

  /** @param name nombre del nuevo overlay.
   * @param baselineVersionId versión de rúbrica sobre la que se basa */
  public record CreateOverlayRequest(
      @NotBlank @Size(max = MAX_NAME_LENGTH) String name, @NotNull UUID baselineVersionId) { }

  @PatchMapping("/{versionId}")
  final ChallengeRubricOverlayService.ChallengeOverlayVersion autosave(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId,
      @RequestHeader("If-Match") long revision,
      @Valid @RequestBody ChallengeRubricOverlayService.OverlayInput input,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return overlayService.autosave(
        new ChallengeRubricOverlayService.AutosaveRequest(
            courseId, challengeId, versionId, revision, input));
  }

  /** Publica una versión de overlay, dejándola como la vigente del desafío.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a publicar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 204 No Content. */
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<Void> publish(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorize(courseId, headers);
    overlayService.publish(courseId, challengeId, versionId, actor);
    return ResponseEntity.noContent().build();
  }

  /** Crea un nuevo borrador de overlay a partir de una versión publicada.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión publicada de la que se parte.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 201 Created con el nuevo borrador. */
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<ChallengeRubricOverlayService.ChallengeOverlayVersion> createNextVersion(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorize(courseId, headers);
    var created = overlayService.createNextVersion(courseId, challengeId, versionId, actor);
    return ResponseEntity.created(
            java.net.URI.create(
                "/api/llm/courses/"
                    + courseId
                    + "/challenges/"
                    + challengeId
                    + "/rubric-overlay/"
                    + created.id()))
        .body(created);
  }

  /** Resuelve el perfil de rúbrica efectivo (overlay + rúbrica base).
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a resolver.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return las dimensiones efectivas resultantes. */
  @GetMapping("/{versionId}/effective")
  public EffectiveProfileResponse effective(
      @PathVariable UUID courseId,
      @PathVariable UUID challengeId,
      @PathVariable UUID versionId,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return new EffectiveProfileResponse(
        overlayService.getEffectiveProfile(courseId, challengeId, versionId));
  }

  private CallerIdentity authorize(UUID courseId, MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    courseAuthorization.requireTeacher(courseId, actor, headers);
    return actor;
  }

  public record ChallengeOverlayPage(
      List<ChallengeRubricOverlayService.ChallengeOverlayVersion> items) { }

  public record EffectiveProfileResponse(
      List<EffectiveRubricResolver.EffectiveDimension> dimensions) { }
}
