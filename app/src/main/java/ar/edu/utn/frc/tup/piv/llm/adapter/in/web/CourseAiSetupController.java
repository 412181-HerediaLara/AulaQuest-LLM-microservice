package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseModelAssignmentController.AssignmentView;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseProviderCredentialController.CreateCourseCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.CredentialSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiSetupService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** "Usar en este curso" (HU 10109): una key del docente (o una nueva), el modelo
 * y las funciones del curso que lo usan, en un solo pedido que se aplica todo o
 * nada. Solo un docente activo del curso con permiso de escritura, y solo con
 * sus propias keys. */
@RestController
public class CourseAiSetupController {
  /** Espacio de nombres de las claves de idempotencia de este endpoint. */
  private static final String OPERATION = "course-ai-setup";

  /** Aplica la key, el modelo y las funciones. */
  private final CourseAiSetupService setup;

  /** Autorización base. */
  private final GoldenSetAuthorization authorization;

  /** Docente activo del curso con escritura. */
  private final CourseAuthorization courses;

  /** Respuestas ya dadas, por Idempotency-Key. */
  private final VerificationIdempotencyPort idempotency;

  /** Guarda y devuelve la respuesta repetida tal cual. */
  private final ObjectMapper mapper;

  /** @param setupParam paso único
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso
   * @param idempotencyParam respuestas por Idempotency-Key
   * @param mapperParam serializador JSON */
  public CourseAiSetupController(
      CourseAiSetupService setupParam, GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam,
      VerificationIdempotencyPort idempotencyParam, ObjectMapper mapperParam) {
    this.setup = setupParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
    this.idempotency = idempotencyParam;
    this.mapper = mapperParam;
  }

  // Con Idempotency-Key, repetir el pedido (un reintento del front tras un corte)
  // devuelve la misma respuesta en lugar de cargar otra key igual; sin el header
  // se comporta como antes.
  /** @param courseId curso
   * @param request una key propia o una nueva, el modelo y las funciones
   * @param idempotencyKey clave del pedido, opcional
   * @return la key, el modelo y cómo quedó cada función */
  @PostMapping("${app.api.private-path}/courses/{courseId}/ai-setup")
  public Object apply(@PathVariable UUID courseId, @Valid @RequestBody SetupRequest request,
      @RequestHeader(name = "Idempotency-Key", required = false) UUID idempotencyKey) {
    CallerIdentity actor = GatewayUserSupport.requireHumanTeacherAccount();
    courses.requireCourseEditor(courseId, authorization::require);
    if (idempotencyKey == null) {
      return applyOnce(courseId, actor.delegatedUserId(), request);
    }
    var replayed = idempotency.replay(OPERATION, actor, idempotencyKey, fingerprint(courseId, request));
    if (replayed.isPresent()) {
      if (request.newCredential() != null && !setup.savedKeyMatches(
          UUID.fromString(replayed.get().path("credential_id").asText()), actor.delegatedUserId(),
          request.newCredential().secrets())) {
        // Misma clave, otra key: es otro pedido aunque el resto coincida.
        throw LlmErrorCode.LLM_IDEMPOTENCY_KEY_REUSED.exceptionWithStatus(
            HttpStatus.UNPROCESSABLE_ENTITY, "La Idempotency-Key fue usada con otro payload");
      }
      return replayed.get();
    }
    try {
      SetupResponse response = applyOnce(courseId, actor.delegatedUserId(), request);
      idempotency.complete(OPERATION, actor, idempotencyKey, response.credentialId(), mapper.valueToTree(response));
      return response;
    } catch (RuntimeException failure) {
      idempotency.release(OPERATION, actor, idempotencyKey);
      throw failure;
    }
  }

  private SetupResponse applyOnce(UUID courseId, UUID teacher, SetupRequest request) {
    var fresh = request.newCredential() == null ? null : new CourseAiSetupService.NewKey(
        request.newCredential().providerKey(), request.newCredential().displayName(),
        request.newCredential().configuration() == null ? Map.of() : request.newCredential().configuration(),
        request.newCredential().secrets() == null ? Map.of() : request.newCredential().secrets());
    var result = setup.apply(new CourseAiSetupService.Request(courseId, teacher,
        new CourseAiSetupService.KeyChoice(request.credentialId(), fresh), request.modelId(), request.kind(),
        request.functions().stream()
            .map(name -> CourseModelAssignmentController.parse(name, "functions")).toList()));
    return new SetupResponse(result.credentialId(),
        new CredentialSummaryResponse.Model(result.model().id(), result.model().modelId(), result.model().kind()),
        result.functions().stream().map(CourseModelAssignmentController::view).toList());
  }

  // La key nueva no entra en la huella: nada derivado del secreto queda en la base.
  private String fingerprint(UUID courseId, SetupRequest request) {
    var key = request.newCredential();
    String canonical = String.join("|", courseId.toString(), String.valueOf(request.credentialId()),
        key == null ? "" : key.providerKey() + ":" + key.displayName() + ":"
            + (key.configuration() == null ? "" : new TreeMap<>(key.configuration())),
        request.modelId(), String.valueOf(request.kind()), String.join(",", request.functions()));
    try {
      return HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 no disponible", impossible);
    }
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
