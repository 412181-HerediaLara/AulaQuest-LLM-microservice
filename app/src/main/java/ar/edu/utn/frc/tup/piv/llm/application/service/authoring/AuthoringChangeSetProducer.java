package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.SecretRedactor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailureException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringChangeSetException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Generates a ChangeSet with the AUTHORING function through the AI Gateway
 * and the cohort budget. Returns validated ChangeSets only. */
@Component
public class AuthoringChangeSetProducer {
  /** Budget exhausted code. */
  static final String BUDGET_EXHAUSTED = "BUDGET_EXHAUSTED";
  /** Course without AI code. */
  static final String AI_DISABLED = "AI_DISABLED";
  /** Missing or disabled deployment code. */
  static final String DEPLOYMENT_UNAVAILABLE = "DEPLOYMENT_UNAVAILABLE";
  /** Invalid model response code. */
  static final String INVALID_CHANGE_SET = "INVALID_CHANGE_SET";
  /** Output cut by the token limit code. */
  static final String OUTPUT_TRUNCATED = "OUTPUT_TRUNCATED";
  /** Characters kept from each end of an invalid raw response. */
  private static final int EXCERPT_EDGE = 300;
  /** Provider timeout code. */
  static final String PROVIDER_TIMEOUT = "PROVIDER_TIMEOUT";
  /** Transient provider unavailable code. */
  static final String PROVIDER_UNAVAILABLE = "PROVIDER_UNAVAILABLE";
  /** Definitive provider rejection code. */
  static final String PROVIDER_REJECTED = "PROVIDER_REJECTED";

  /** Producer logger. */
  private static final Logger LOG = LoggerFactory.getLogger(AuthoringChangeSetProducer.class);

  /** System instruction: closed contract, no markdown. */
  private static final String SYSTEM_PROMPT =
      """
      You are a practical challenge authoring copilot.
      Return EXCLUSIVELY a valid JSON object with this schema, without markdown,
      without explanation and without text outside the JSON:
      {"schema_version":1,"request_id":"uuid","course_cohort_id":"uuid",
       "challenge_id":"uuid","base_revision":"string","snapshot_sha256":"string",
       "summary":"string","operations":[{"operation":"CREATE|MODIFY|DELETE",
       "path":"relative/path","before_sha256":"hex o null","after_content":"string o null"}]}
      Rules: do not invent request_id, course_cohort_id, challenge_id, base_revision or
      snapshot_sha256; copy the values from the request. CREATE has before_sha256 null and
      complete after_content. MODIFY and DELETE carry the snapshot before_sha256.
      DELETE has after_content null. Paths are relative, normalized, without ..,
      without absolute paths and never .git. Do not exceed the request size limits.
      """;

  /** AI Gateway invocation. */
  private final ModelInvocationService models;
  /** Existing course budget. */
  private final CourseBudgetGate budget;
  /** Strict ChangeSet validator. */
  private final ChangeSetJsonReader reader;
  /** Prompt serializer. */
  private final ObjectMapper mapper;
  /** Validated content hashes. */
  private final AuthoringHashes hashes;
  /** Guarda de IA del curso; nunca {@code null} en producción. */
  private final CourseAiGuard guard;

  /**
   * @param modelsParam AI Gateway invocation
   * @param budgetParam existing course budget
   * @param readerParam strict validator
   * @param mapperParam JSON serializer
   * @param hashesParam hashes
   * @param guardParam guarda de IA del curso
   */
  public AuthoringChangeSetProducer(
      ModelInvocationService modelsParam,
      CourseBudgetGate budgetParam,
      ChangeSetJsonReader readerParam,
      ObjectMapper mapperParam,
      AuthoringHashes hashesParam,
      CourseAiGuard guardParam) {
    this.models = modelsParam;
    this.budget = budgetParam;
    this.reader = readerParam;
    this.mapper = mapperParam;
    this.hashes = hashesParam;
    this.guard = guardParam;
  }

  // Validated ChangeSet and the deployment audit metadata.
  public record Produced(
      AuthoringChangeSet changeSet,
      String contentJson,
      String contentSha256,
      UUID deploymentId,
      String provider,
      String modelId) { }

  /**
   * @param request claimed request
   * @param timeout invocation limit
   * @return the validated ChangeSet
   */
  public Produced produce(AuthoringRequest request, Duration timeout) {
    if (guard != null) {
      // Revalidación en el worker: el curso pudo deshabilitar la IA mientras
      // el pedido esperaba en la cola. No se llama al modelo ni se reintenta.
      try {
        guard.requireAi(request.courseCohortId(), AiCallDomain.AUTHORING);
      } catch (CourseAiDisabledException disabled) {
        throw new AuthoringFailureException(
            AI_DISABLED, "This course does not use AI.", false, disabled);
      }
    }
    // La bolsa del curso es de las keys de la plataforma: con ella agotada solo
    // sirve la key personal del docente, sin caer a la del sistema.
    boolean exhausted = budget.exhausted(request.courseCohortId());
    ModelInvocationResult result;
    try {
      result =
          AiCallScope.with(
              new AiCallAttribution(
                  AiCallDomain.AUTHORING, request.courseCohortId(), request.requestedBy()),
              () ->
                  exhausted
                      ? models.invokeWithPersonalKeyOnly(
                              ModelFunction.AUTHORING, SYSTEM_PROMPT, userPrompt(request), timeout)
                          .orElse(null)
                      : models.invoke(
                          ModelFunction.AUTHORING,
                          SYSTEM_PROMPT,
                          userPrompt(request),
                          timeout));
    } catch (RuntimeException failure) {
      throw classify(failure);
    }
    if (result == null) {
      throw new AuthoringFailureException(
          BUDGET_EXHAUSTED, "The course AI budget is exhausted", false);
    }
    AuthoringChangeSet changeSet;
    try {
      changeSet = reader.read(result.text(), request);
    } catch (InvalidAuthoringChangeSetException invalid) {
      // Both failures are model-side and usually transient: the worker retries
      // within its attempt budget. The excerpt tells fences from truncation.
      String excerpt = excerpt(result.text());
      LOG.warn("Authoring request {} produced an invalid ChangeSet: {} {}",
          request.id(), invalid.getMessage(), excerpt);
      if (result.truncated()) {
        throw new AuthoringFailureException(
            OUTPUT_TRUNCATED,
            "The model output was cut by the token limit. " + excerpt,
            true,
            invalid);
      }
      throw new AuthoringFailureException(
          INVALID_CHANGE_SET, invalid.getMessage() + ". " + excerpt, true, invalid);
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

  // Total length plus the first and last characters of the raw response, with
  // secret literals redacted. The columns are TEXT, so no truncation is needed.
  static String excerpt(String text) {
    if (text == null) {
      return "raw_length=0";
    }
    String safe = SecretRedactor.redact(text);
    if (safe.length() <= 2 * EXCERPT_EDGE) {
      return "raw_length=" + text.length() + " raw=[" + safe + "]";
    }
    return "raw_length=" + text.length()
        + " head=[" + safe.substring(0, EXCERPT_EDGE)
        + "] tail=[" + safe.substring(safe.length() - EXCERPT_EDGE) + "]";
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
      throw new IllegalStateException("Could not build the authoring prompt", exception);
    }
  }

  private static AuthoringFailureException classify(RuntimeException failure) {
    if (failure instanceof AuthoringFailureException authoring) {
      return authoring;
    }
    boolean first = true;
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      AuthoringFailureException classified = classifyCause(cause);
      if (classified != null) {
        return classified;
      }
      if (cause instanceof IllegalStateException && !first) {
        break;
      }
      first = false;
    }
    if (failure instanceof IllegalStateException) {
      return new AuthoringFailureException(
          DEPLOYMENT_UNAVAILABLE, "No AUTHORING model is available for the cohort", false);
    }
    return new AuthoringFailureException(
        PROVIDER_UNAVAILABLE, "ChangeSet generation failed", false);
  }

  private static AuthoringFailureException classifyCause(Throwable cause) {
    if (cause instanceof BudgetExceededException) {
      return new AuthoringFailureException(
          BUDGET_EXHAUSTED, "The course AI budget is exhausted", false);
    }
    if (cause instanceof CourseAiDisabledException) {
      return new AuthoringFailureException(AI_DISABLED, "This course does not use AI.", false);
    }
    if (cause instanceof ModelTimeoutException) {
      return new AuthoringFailureException(
          PROVIDER_TIMEOUT, "The provider did not answer in time", true);
    }
    if (cause instanceof ProviderUnavailableException) {
      return new AuthoringFailureException(
          PROVIDER_UNAVAILABLE, "The provider is unavailable", true);
    }
    if (cause instanceof InvalidModelResponseException) {
      return new AuthoringFailureException(
          INVALID_CHANGE_SET, "The model response is not a valid ChangeSet", false);
    }
    if (cause instanceof ProviderException provider) {
      return providerFailure(provider);
    }
    return null;
  }

  private static AuthoringFailureException providerFailure(ProviderException provider) {
    String code = provider.code() == null ? "" : provider.code().toUpperCase(Locale.ROOT);
    boolean retryable =
        "PROVIDER_CONNECTION_FAILED".equals(code)
            || "PROVIDER_HTTP_429".equals(code)
            || code.startsWith("PROVIDER_HTTP_5");
    return new AuthoringFailureException(
        retryable ? PROVIDER_UNAVAILABLE : PROVIDER_REJECTED,
        retryable ? "The provider is unavailable" : "The provider rejected the request",
        retryable);
  }

  /** Snapshot file in the prompt, with stable keys.
   * @param path relative path
   * @param content file content
   * @param sha256 content hash */
  private record PromptFile(
      String path,
      String content,
      String sha256) {

    static PromptFile of(SnapshotFile file) {
      return new PromptFile(file.path(), file.content(), file.sha256());
    }
  }
}
