package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.AssistedProposalResponses;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.SyntheticProposalResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricRules;
import ar.edu.utn.frc.tup.piv.llm.application.service.SyntheticGoldenSetProposalService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Casos sintéticos de golden set. Sin rúbrica en el pedido devuelve las
 * plantillas de siempre; con rúbrica (y el asistente encendido) la IA arma
 * los casos y sugiere sus notas, en borrador hasta que el docente los cargue. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/synthetic-golden-set-cases")
public class SyntheticGoldenSetController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Genera propuestas de casos sintéticos de golden set con el modelo
   * evaluador. */
  private final SyntheticGoldenSetProposalService service;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courseAuthorization;

  /** Asistente del evaluador; vacío si está apagado. */
  private final Optional<EvaluatorAuthoringService> authoring;

  /** Lector del resultado guardado. */
  private final ObjectMapper mapper;

  /** @param serviceParam servicio de propuestas sintéticas de golden set.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre */
  public SyntheticGoldenSetController(
      SyntheticGoldenSetProposalService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this(serviceParam, authorizationParam, courseAuthorizationParam, null, new ObjectMapper());
  }

  /** @param serviceParam servicio de propuestas de plantilla
   * @param authorizationParam resolución de identidad del llamador
   * @param courseAuthorizationParam autorización docente del curso
   * @param authoringParam asistente del evaluador, si está encendido
   * @param mapperParam lector JSON */
  @Autowired
  public SyntheticGoldenSetController(
      SyntheticGoldenSetProposalService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      ObjectProvider<EvaluatorAuthoringService> authoringParam,
      ObjectMapper mapperParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.authoring = Optional.ofNullable(authoringParam).map(ObjectProvider::getIfAvailable);
    this.mapper = mapperParam;
  }

  /** Genera propuestas de casos sintéticos de golden set para el curso.
   * @param courseId curso propietario del golden set.
   * @param idempotencyKey clave del pedido asistido, opcional
   * @param request cantidad y, para el asistido, enunciado y rúbrica
   * @return 202 Accepted con el resultado de la propuesta. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<SyntheticProposalResponse> propose(
      @PathVariable UUID courseId,
      @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey,
      @RequestBody(required = false) ProposeRequest request) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    if (request != null && request.dimensions() != null) {
      return ResponseEntity.accepted().body(assisted(courseId, idempotencyKey, request, actor));
    }
    int count = request != null && request.count() != null ? request.count() : 2;
    var result = service.propose(courseId, count);
    return ResponseEntity.accepted().body(SyntheticProposalResponse.from(result));
  }

  /** @param courseId curso
   * @param proposalId propuesta asistida
   * @return estado y, si terminó, los casos con sus notas sugeridas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{proposalId}")
  public SyntheticProposalResponse get(@PathVariable UUID courseId, @PathVariable UUID proposalId) {
    var actor = authorization.requirePermittedUserOrService();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return authoring.flatMap(a -> a.find(courseId, AuthoringJobKind.GOLDEN_SET_PROPOSAL, proposalId))
        .map(job -> AssistedProposalResponses.from(job, mapper))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "La propuesta no existe"));
  }

  private SyntheticProposalResponse assisted(UUID courseId, UUID key, ProposeRequest request, CallerIdentity actor) {
    var assistant = authoring.orElseThrow(
        () -> LlmErrorCode.AI_DISABLED.exception("El golden set asistido no está habilitado"));
    GoldenSetProposalInput input;
    try {
      input = request.toDomain();
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    } catch (RubricRejectedException rejected) {
      throw RubricRules.coded(rejected);
    }
    var job = assistant.submit(new EvaluatorAuthoringService.Submission(
        courseId, AuthoringJobKind.GOLDEN_SET_PROPOSAL, input, key), actor);
    return AssistedProposalResponses.from(job, mapper);
  }

  /** @param count cantidad de casos a proponer, o {@code null}
   * @param teacherPrompt prompt del docente, opcional (solo asistido)
   * @param challengeContext enunciado del desafío (asistido)
   * @param dimensions rúbrica 1..N; si viene, la propuesta es asistida */
  public record ProposeRequest(
      Integer count,
      @JsonProperty("teacher_prompt") String teacherPrompt,
      @JsonProperty("challenge_context") ChallengeContext challengeContext,
      List<RubricDimensionRequest> dimensions) {

    /** @param countParam cantidad de casos de plantilla */
    public ProposeRequest(Integer countParam) {
      this(countParam, null, null, null);
    }

    GoldenSetProposalInput toDomain() {
      if (challengeContext == null || dimensions.stream().anyMatch(java.util.Objects::isNull)) {
        throw new IllegalArgumentException("challenge_context and dimensions are required");
      }
      return new GoldenSetProposalInput(teacherPrompt, challengeContext.statement(),
          challengeContext.externalChallengeId(), dimensions.stream().map(RubricDimensionRequest::toDomain).toList(),
          count == null ? GoldenSetProposalInput.MAX_CASES : count);
    }
  }

  /** @param externalChallengeId identificador del desafío, opcional
   * @param statement enunciado, sin la solución */
  public record ChallengeContext(
      @JsonProperty("external_challenge_id") String externalChallengeId, String statement) { }
}
