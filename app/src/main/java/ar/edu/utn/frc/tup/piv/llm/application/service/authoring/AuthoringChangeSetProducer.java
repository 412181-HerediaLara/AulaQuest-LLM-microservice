package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailureException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringChangeSetException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Genera un ChangeSet con la función AUTHORING, por el AI Gateway y el
 * presupuesto de la cohorte. Sólo devuelve ChangeSets validados. */
@Component
public class AuthoringChangeSetProducer {
  /** Código de presupuesto agotado. */
  static final String BUDGET_EXHAUSTED = "BUDGET_EXHAUSTED";
  /** Código de curso sin IA. */
  static final String AI_DISABLED = "AI_DISABLED";
  /** Código de deployment ausente o deshabilitado. */
  static final String DEPLOYMENT_UNAVAILABLE = "DEPLOYMENT_UNAVAILABLE";
  /** Código de respuesta inválida del modelo. */
  static final String INVALID_CHANGE_SET = "INVALID_CHANGE_SET";
  /** Código de timeout del proveedor. */
  static final String PROVIDER_TIMEOUT = "PROVIDER_TIMEOUT";
  /** Código de proveedor transitoriamente no disponible. */
  static final String PROVIDER_UNAVAILABLE = "PROVIDER_UNAVAILABLE";
  /** Código de rechazo definitivo del proveedor. */
  static final String PROVIDER_REJECTED = "PROVIDER_REJECTED";

  /** Instrucción de sistema: contrato cerrado, sin markdown. */
  private static final String SYSTEM_PROMPT =
      """
      Sos un copiloto de autoría de desafíos prácticos.
      Devolvés EXCLUSIVAMENTE un objeto JSON válido con este schema, sin markdown,
      sin explicación y sin texto fuera del JSON:
      {"schema_version":1,"request_id":"uuid","course_cohort_id":"uuid",
       "challenge_id":"uuid","base_revision":"string","snapshot_sha256":"string",
       "summary":"string","operations":[{"operation":"CREATE|MODIFY|DELETE",
       "path":"relative/path","before_sha256":"hex o null","after_content":"string o null"}]}
      Reglas: no inventes request_id, course_cohort_id, challenge_id, base_revision ni
      snapshot_sha256; copiá los valores del pedido. CREATE lleva before_sha256 null y
      after_content completo. MODIFY y DELETE llevan before_sha256 del snapshot.
      DELETE lleva after_content null. Las rutas son relativas, normalizadas, sin ..,
      sin ruta absoluta y nunca .git. No superes los límites de tamaño del pedido.
      """;

  /** Invocación por el AI Gateway. */
  private final ModelInvocationService models;
  /** Bolsa existente del curso. */
  private final CourseBudgetGate budget;
  /** Validador estricto del ChangeSet. */
  private final ChangeSetJsonReader reader;
  /** Serializador del prompt. */
  private final ObjectMapper mapper;
  /** Huellas del contenido validado. */
  private final AuthoringHashes hashes;

  /**
   * @param modelsParam invocación por el AI Gateway
   * @param budgetParam bolsa existente del curso
   * @param readerParam validador estricto
   * @param mapperParam serializador JSON
   * @param hashesParam huellas
   */
  public AuthoringChangeSetProducer(
      ModelInvocationService modelsParam,
      CourseBudgetGate budgetParam,
      ChangeSetJsonReader readerParam,
      ObjectMapper mapperParam,
      AuthoringHashes hashesParam) {
    this.models = modelsParam;
    this.budget = budgetParam;
    this.reader = readerParam;
    this.mapper = mapperParam;
    this.hashes = hashesParam;
  }

  /** ChangeSet validado y su metadata de auditoría.
   * @param changeSet ChangeSet validado
   * @param contentJson JSON compacto con claves snake_case
   * @param contentSha256 hash del JSON
   * @param deploymentId deployment usado
   * @param provider proveedor
   * @param modelId modelo */
  public record Produced(
      AuthoringChangeSet changeSet,
      String contentJson,
      String contentSha256,
      UUID deploymentId,
      String provider,
      String modelId) { }

  /**
   * @param request pedido reclamado
   * @param timeout límite de la invocación
   * @return el ChangeSet validado
   */
  public Produced produce(AuthoringRequest request, java.time.Duration timeout) {
    if (budget.exhausted(request.courseCohortId())) {
      throw new AuthoringFailureException(
          BUDGET_EXHAUSTED, "La bolsa de IA del curso está agotada", false);
    }
    ModelInvocationResult result;
    try {
      result =
          AiCallScope.with(
              new AiCallAttribution(
                  AiCallDomain.AUTHORING, request.courseCohortId(), request.requestedBy()),
              () ->
                  models.invoke(
                      ModelFunction.AUTHORING,
                      SYSTEM_PROMPT,
                      userPrompt(request),
                      timeout));
    } catch (AuthoringFailureException failure) {
      throw failure;
    } catch (RuntimeException failure) {
      throw classify(failure);
    }
    AuthoringChangeSet changeSet;
    try {
      changeSet = reader.read(result.text(), request);
    } catch (InvalidAuthoringChangeSetException invalid) {
      throw new AuthoringFailureException(INVALID_CHANGE_SET, invalid.getMessage(), false);
    }
    String contentJson = reader.write(changeSet);
    return new Produced(
        changeSet,
        contentJson,
        hashes.sha256(contentJson),
        result.deploymentId(),
        result.provider(),
        result.model());
  }

  private String userPrompt(AuthoringRequest request) {
    try {
      String files =
          mapper.writeValueAsString(
              request.snapshot().stream().map(PromptFile::of).toList());
      return "request_id: " + request.id()
          + "\ncourse_cohort_id: " + request.courseCohortId()
          + "\nchallenge_id: " + request.challengeId()
          + "\nbase_revision: " + request.baseRevision()
          + "\nsnapshot_sha256: " + request.snapshotSha256()
          + "\ninstruction:\n" + request.instruction()
          + "\nsnapshot:\n" + files;
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo armar el prompt de autoría", exception);
    }
  }

  private static AuthoringFailureException classify(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof BudgetExceededException) {
        return new AuthoringFailureException(
            BUDGET_EXHAUSTED, "La bolsa de IA del curso está agotada", false);
      }
      if (cause instanceof CourseAiDisabledException) {
        return new AuthoringFailureException(AI_DISABLED, "Este curso no usa IA.", false);
      }
      if (cause instanceof ModelTimeoutException) {
        return new AuthoringFailureException(
            PROVIDER_TIMEOUT, "El proveedor no respondió a tiempo", true);
      }
      if (cause instanceof ProviderUnavailableException) {
        return new AuthoringFailureException(
            PROVIDER_UNAVAILABLE, "El proveedor no está disponible", true);
      }
      if (cause instanceof InvalidModelResponseException) {
        return new AuthoringFailureException(
            INVALID_CHANGE_SET, "La respuesta del modelo no es un ChangeSet válido", false);
      }
      if (cause instanceof ProviderException provider) {
        return providerFailure(provider);
      }
      if (cause instanceof IllegalStateException && cause != failure) {
        break;
      }
    }
    if (failure instanceof IllegalStateException) {
      return new AuthoringFailureException(
          DEPLOYMENT_UNAVAILABLE, "No hay un modelo AUTHORING disponible para la cohorte", false);
    }
    return new AuthoringFailureException(
        PROVIDER_UNAVAILABLE, "La generación del ChangeSet falló", false);
  }

  private static AuthoringFailureException providerFailure(ProviderException provider) {
    String code = provider.code() == null ? "" : provider.code().toUpperCase(Locale.ROOT);
    boolean retryable =
        "PROVIDER_CONNECTION_FAILED".equals(code)
            || "PROVIDER_HTTP_429".equals(code)
            || code.startsWith("PROVIDER_HTTP_5");
    return new AuthoringFailureException(
        retryable ? PROVIDER_UNAVAILABLE : PROVIDER_REJECTED,
        retryable ? "El proveedor no está disponible" : "El proveedor rechazó la solicitud",
        retryable);
  }

  /** Archivo del snapshot en el prompt, con claves estables. */
  private record PromptFile(
      String path,
      String content,
      @JsonProperty("sha256") String sha256) {

    static PromptFile of(SnapshotFile file) {
      return new PromptFile(file.path(), file.content(), file.sha256());
    }
  }
}
