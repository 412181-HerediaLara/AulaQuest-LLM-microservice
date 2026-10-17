package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.RequestInProgressException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.CorrectionCommandValidator.ValidCorrection;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionPath;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageCorrector;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTerms;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceMaterial;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.stereotype.Service;

/**
 * Corrige una pregunta abierta para Tema 04 (LLM-EP12-H01 y H02): valida,
 * reserva la clave, mide la cobertura, deja lo dudoso de un curso con IA
 * al camino con IA y guarda la respuesta: un reintento no paga dos veces.
 * Nunca escribe en logs la respuesta, el enunciado ni el material.
 */
@Service
@OpenAnswerCorrectionEnabled
public class OpenAnswerCorrectionService {

  /** Operación bajo la que se guardan las claves de idempotencia. */
  static final String OPERATION = "open-answer-correction";

  /** Versión de las reglas del camino sin IA. */
  static final String CORRECTOR_VERSION = "open-answer-no-ai-v1";

  /** Versión del camino con IA: reglas, embeddings y juez. */
  static final String AI_CORRECTOR_VERSION = "open-answer-ai-v1";

  /** Métrica de correcciones por camino, motivo y origen del material. */
  static final String CORRECTIONS = "llm.open_answer.corrections";

  /** El pedido no trae usuario: la clave es única por servicio que llama. */
  static final UUID NO_DELEGATED_USER = new UUID(0L, 0L);

  /** Detector de instrucciones dirigidas a un modelo en la respuesta. */
  private static final UntrustedTextScreen TEXT_SCREEN = new UntrustedTextScreen();

  /** Registro de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(OpenAnswerCorrectionService.class);

  /** Material de referencia de la pregunta. */
  private final ReferenceMaterialService references;

  /** Registro compartido de idempotencia. */
  private final VerificationIdempotencyPort idempotency;

  /** Serializa la respuesta guardada y el fingerprint del pedido. */
  private final ObjectMapper mapper;

  /** Umbrales por defecto y tope de términos del material. */
  private final OpenAnswerProperties properties;

  /** Métricas de observabilidad. */
  private final MeterRegistry meters;

  /** Camino con IA para lo que las reglas dejan en duda. */
  private final AiCorrectionRefiner refiner;

  /** @param referencesParam material de referencia
   * @param idempotencyParam registro de idempotencia
   * @param mapperParam mapper Jackson
   * @param propertiesParam configuración del corrector
   * @param metersParam registro de métricas
   * @param refinerParam camino con IA */
  public OpenAnswerCorrectionService(
      ReferenceMaterialService referencesParam,
      VerificationIdempotencyPort idempotencyParam,
      ObjectMapper mapperParam,
      OpenAnswerProperties propertiesParam,
      MeterRegistry metersParam,
      AiCorrectionRefiner refinerParam) {
    this.references = referencesParam;
    this.idempotency = idempotencyParam;
    this.mapper = mapperParam;
    this.properties = propertiesParam;
    this.meters = metersParam;
    this.refiner = refinerParam;
  }

  /** Sugiere la corrección de una respuesta abierta.
   * @param command pedido de corrección
   * @param key clave de idempotencia
   * @param caller servicio que llama, ya autorizado
   * @return la sugerencia; la misma ante un reintento con la misma clave */
  public OpenAnswerCorrectionResult correct(
      OpenAnswerCorrectionCommand command, UUID key, CallerIdentity caller) {
    ValidCorrection valid =
        CorrectionCommandValidator.validate(command, properties.defaultTolerance());
    CallerIdentity owner = new CallerIdentity(
        caller.serviceId(), NO_DELEGATED_USER, caller.requestId(), caller.traceparent());
    Optional<JsonNode> stored = reserve(owner, key, fingerprint(command));
    if (stored.isPresent()) {
      return read(stored.get());
    }
    boolean completed = false;
    try {
      OpenAnswerCorrectionResult result = evaluate(command.courseCohortId(), valid);
      idempotency.complete(OPERATION, owner, key, null, mapper.valueToTree(result));
      completed = true;
      record(result, caller.requestId());
      return result;
    } finally {
      if (!completed) {
        idempotency.release(OPERATION, owner, key);
      }
    }
  }

  private OpenAnswerCorrectionResult evaluate(UUID courseCohortId, ValidCorrection valid) {
    ReferenceMaterial reference = references.referenceFor(courseCohortId, valid.origin());
    List<String> keyTerms = reference.isPresent()
        ? KeyTerms.of(reference.fragments(), valid.referenceAnswer(), properties.maxFragmentTerms())
        : List.of();
    CorrectionVerdict verdict =
        CoverageCorrector.correct(valid.studentAnswer(), keyTerms, valid.tolerance());
    boolean suspect = TEXT_SCREEN.rejectionReason(valid.studentAnswer()).isPresent();
    Optional<CorrectionVerdict> withAi = refiner.refine(
        new AiCorrectionRefiner.AiQuestion(courseCohortId, valid.questionStatement(),
            reference.fragments(), valid.studentAnswer(), suspect),
        verdict);
    if (withAi.isPresent()) {
      return new OpenAnswerCorrectionResult(
          withAi.get(), CorrectionPath.AI, reference.kind(), suspect, AI_CORRECTOR_VERSION);
    }
    return new OpenAnswerCorrectionResult(
        verdict, CorrectionPath.NO_AI, reference.kind(), suspect, CORRECTOR_VERSION);
  }

  // La misma clave con otro cuerpo es un error del llamador; con el pedido
  // original todavía en curso, un reintento prematuro.
  private Optional<JsonNode> reserve(CallerIdentity owner, UUID key, String fingerprint) {
    try {
      return idempotency.replay(OPERATION, owner, key, fingerprint);
    } catch (IllegalArgumentException exception) {
      throw new IdempotencyKeyReusedException(exception);
    } catch (IllegalStateException exception) {
      throw new RequestInProgressException(exception);
    } catch (InvalidDataAccessApiUsageException exception) {
      // Spring traduce las dos anteriores al salir del repositorio (mismo
      // criterio que FundsBookkeeping); cualquier otra causa es un error real.
      if (exception.getCause() instanceof IllegalArgumentException) {
        throw new IdempotencyKeyReusedException(exception);
      }
      if (exception.getCause() instanceof IllegalStateException) {
        throw new RequestInProgressException(exception);
      }
      throw exception;
    }
  }

  private OpenAnswerCorrectionResult read(JsonNode stored) {
    try {
      return mapper.treeToValue(stored, OpenAnswerCorrectionResult.class);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("La respuesta guardada no se puede leer", exception);
    }
  }

  private String fingerprint(OpenAnswerCorrectionCommand command) {
    try {
      byte[] canonical = mapper.writeValueAsString(command).getBytes(StandardCharsets.UTF_8);
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
    } catch (JsonProcessingException | NoSuchAlgorithmException exception) {
      throw new IllegalStateException("No se pudo calcular el fingerprint del pedido", exception);
    }
  }

  private void record(OpenAnswerCorrectionResult result, String requestId) {
    meters.counter(
            CORRECTIONS,
            "path", result.path().name(),
            "review_reason", result.verdict().reason().name(),
            "reference_kind", result.referenceKind().name(),
            "suspect_answer", Boolean.toString(result.suspectAnswer()))
        .increment();
    if (LOG.isInfoEnabled()) {
      LOG.info(
          "Corrección de pregunta abierta request_id={} path={} review_reason={} reference_kind={}"
              + " suspect_answer={}",
          requestId,
          result.path(),
          result.verdict().reason(),
          result.referenceKind(),
          result.suspectAnswer());
    }
  }
}
