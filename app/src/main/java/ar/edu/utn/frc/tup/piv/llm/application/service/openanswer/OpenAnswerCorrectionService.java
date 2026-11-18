package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.RequestInProgressException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.CorrectionCommandValidator.ValidCorrection;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionPath;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageCorrector;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageRules;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTerms;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.KeyTermsRules;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.LanguageDetector;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.LightStemmer;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReferenceMaterial;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermAnalyzer;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermLanguage;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TermStemmer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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

  /** Versión de las reglas del camino sin IA (registro 2026-11-06): con
   * respuesta modelo el material no suma y el enunciado no cuenta. */
  static final String CORRECTOR_VERSION = "open-answer-no-ai-v2";

  /** Versión de las reglas anteriores, si se vuelve a ellas. */
  static final String LEGACY_CORRECTOR_VERSION = "open-answer-no-ai-v1";

  /** Versión con el idioma detectado (registros 2026-11-07): las reglas de
   * v2 con las palabras vacías del idioma de cada texto y su raíz. Desde el
   * registro 2026-11-16 la raíz del español junta familias: era v3. */
  static final String LANGUAGE_CORRECTOR_VERSION = "open-answer-no-ai-v5";

  /** Versión con la negación (registro 2026-11-08): v5 y un término negado
   * no cuenta si la respuesta modelo lo afirma. Con la raíz de antes, v4. */
  static final String NEGATION_CORRECTOR_VERSION = "open-answer-no-ai-v6";

  /** Versión del camino con IA: evaluación con la rúbrica del docente
   * (registro 2026-10-23). La v1 era similitud por embeddings y juez. */
  static final String AI_CORRECTOR_VERSION = "open-answer-ai-v2";

  /** Versión del camino con IA con criterios con peso: total ponderado y
   * umbral redondeado (registro 2026-10-31). */
  static final String AI_CRITERIA_CORRECTOR_VERSION = "open-answer-ai-v3";

  /** Métrica de correcciones por camino, motivo y origen del material. */
  static final String CORRECTIONS = "llm.open_answer.corrections";

  /** El pedido no trae usuario: la clave es única por servicio que llama. */
  static final UUID NO_DELEGATED_USER = new UUID(0L, 0L);

  /** Raíz de cada término con la detección encendida: el stemmer propio (paso 3). */
  private static final TermStemmer STEMMER = LightStemmer.INSTANCE;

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

  /** Si los términos del enunciado se priorizan sobre los del fragmento. */
  private boolean statementTermsFirst = true;

  /** Términos que suma el material cuando hay respuesta modelo. */
  private int materialTermsWithReference =
      OpenAnswerKeyTermsProperties.DEFAULT_MATERIAL_TERMS_WITH_REFERENCE;

  /** Si las palabras del enunciado dejan de contar como términos clave. */
  private boolean excludeStatementTerms = true;

  /** Si el enunciado cuenta cuando la respuesta cubre otro término. */
  private boolean statementTermsWhenCovered = true;

  /** Si se detecta el idioma de la pregunta y de la respuesta. */
  private boolean detectLanguage;

  /** Si un término negado deja de contar. */
  private boolean negation;

  /** Si los términos pesan por su rareza. */
  private boolean termWeights;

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

  /** Lee el interruptor de prioridad del enunciado; sin él queda encendido.
   * @param materialProperties configuración del material del corrector */
  @Autowired(required = false)
  void setMaterialProperties(OpenAnswerMaterialProperties materialProperties) {
    this.statementTermsFirst = materialProperties == null
        || !Boolean.FALSE.equals(materialProperties.statementTermsFirst());
  }

  /** Lee las reglas de los términos clave; sin ellas valen las del 2026-11-06.
   * @param keyTermsProperties configuración de los términos clave */
  @Autowired(required = false)
  void setKeyTermsProperties(OpenAnswerKeyTermsProperties keyTermsProperties) {
    if (keyTermsProperties != null) {
      this.materialTermsWithReference = keyTermsProperties.materialTermsOrDefault();
      this.excludeStatementTerms = keyTermsProperties.excludesStatementTerms();
      this.statementTermsWhenCovered = keyTermsProperties.countsStatementTermsWhenCovered();
    }
  }

  /** Lee si se detecta el idioma; sin configuración, no (todo en español).
   * @param languageProperties configuración del idioma */
  @Autowired(required = false)
  void setLanguageProperties(OpenAnswerLanguageProperties languageProperties) {
    this.detectLanguage = languageProperties != null && languageProperties.detects();
  }

  /** Lee la negación y el peso; sin configuración, ninguno de los dos.
   * @param coverageProperties configuración de la cobertura */
  @Autowired(required = false)
  void setCoverageProperties(OpenAnswerCoverageProperties coverageProperties) {
    this.negation = coverageProperties != null && coverageProperties.negates();
    this.termWeights = coverageProperties != null && coverageProperties.weighs();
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
    Optional<JsonNode> stored = reserve(owner, key, fingerprint(canonical(command, valid)));
    if (stored.isPresent()) {
      return read(stored.get());
    }
    boolean completed = false;
    try {
      OpenAnswerCorrectionResult result = evaluate(command.courseCohortId(), valid, command.aiRequested());
      // D7: una falla de la IA no queda fijada; el finally libera la clave y
      // un reintento con la misma vuelve a intentar con IA.
      if (result.aiOutcome() != AiOutcome.UNAVAILABLE) {
        idempotency.complete(OPERATION, owner, key, null, mapper.valueToTree(result));
        completed = true;
      }
      record(result, caller.requestId());
      return result;
    } finally {
      if (!completed) {
        idempotency.release(OPERATION, owner, key);
      }
    }
  }

  // aiRequested en false: el docente apagó la IA en la pregunta, así que ni
  // se consulta el modo del curso; queda la sugerencia sin IA (2026-11-03).
  private OpenAnswerCorrectionResult evaluate(UUID courseCohortId, ValidCorrection valid,
      boolean aiRequested) {
    ReferenceMaterial reference = references.referenceFor(
        courseCohortId, valid.origin(), valid.questionStatement(), aiRequested);
    KeyTermsRules rules = keyTermsRules();
    TermAnalyzer questionTerms = TermAnalyzer.SPANISH;
    TermAnalyzer answerTerms = TermAnalyzer.SPANISH;
    if (detectLanguage) {
      TermLanguage language = LanguageDetector.forQuestion(valid.questionStatement(),
          valid.referenceAnswer(), reference.fragments());
      questionTerms = new TermAnalyzer(language, STEMMER);
      answerTerms = new TermAnalyzer(
          LanguageDetector.forAnswer(valid.studentAnswer(), language), STEMMER);
    }
    List<String> keyTerms = KeyTerms.of(reference.fragments(), valid.referenceAnswer(),
        valid.questionStatement(), rules, questionTerms);
    CoverageRules coverage = CoverageRules.of(negation, termWeights, valid.referenceAnswer(),
        reference.fragments(), keyTerms, questionTerms).withStatementTerms(
            KeyTerms.statementTermsOf(keyTerms, valid.questionStatement(), rules, questionTerms));
    // Se compara por raíz, pero el docente ve las palabras del material.
    CorrectionVerdict verdict = CoverageCorrector.correct(
        valid.studentAnswer(), keyTerms, valid.tolerance(), answerTerms, coverage)
        .withTermsAs(questionTerms.surfaceForms(referenceTexts(valid, reference)));
    boolean suspect = TEXT_SCREEN.rejectionReason(valid.studentAnswer()).isPresent()
        || TEXT_SCREEN.hasInstructionEvasion(valid.studentAnswer());
    AiCorrectionRefiner.AiRefinement withAi = aiRequested
        ? refiner.refine(
            new AiCorrectionRefiner.AiQuestion(courseCohortId, valid.questionStatement(),
                valid.gradingInstructions(), reference.fragments(), valid.studentAnswer(), suspect,
                valid.criteria(), valid.teacherContext(), valid.penalties()),
            verdict)
        : AiCorrectionRefiner.AiRefinement.notApplied();
    if (withAi.outcome() == AiOutcome.APPLIED) {
      String version = withAi.evaluation().criteria().isEmpty()
          ? AI_CORRECTOR_VERSION : AI_CRITERIA_CORRECTOR_VERSION;
      return new OpenAnswerCorrectionResult(withAi.verdict(), CorrectionPath.AI, reference.kind(),
          suspect, version, AiOutcome.APPLIED, withAi.evaluation());
    }
    return new OpenAnswerCorrectionResult(verdict, CorrectionPath.NO_AI, reference.kind(), suspect,
        correctorVersion(rules, detectLanguage, coverage), withAi.outcome(), null, withAi.unavailableReason());
  }

  // De dónde salen los términos clave: la respuesta modelo,
  // el material y, al final, el enunciado.
  private static List<String> referenceTexts(ValidCorrection valid, ReferenceMaterial reference) {
    List<String> texts = new ArrayList<>();
    if (valid.referenceAnswer() != null) {
      texts.add(valid.referenceAnswer());
    }
    texts.addAll(reference.fragments());
    texts.add(valid.questionStatement());
    return texts;
  }

  // El material nunca aporta más con respuesta modelo que sin ella. El
  // enunciado condicional (registro 2026-11-16) va con el stemmer: sin él,
  // "normalizar" y "normalización" ya son términos distintos.
  private KeyTermsRules keyTermsRules() {
    int max = properties.maxFragmentTerms();
    return new KeyTermsRules(max, Math.min(materialTermsWithReference, max), statementTermsFirst,
        excludeStatementTerms, statementTermsWhenCovered && detectLanguage && excludeStatementTerms);
  }

  // v6 es v5 con la negación; otra combinación suma -neg y -weighted.
  private static String correctorVersion(KeyTermsRules rules, boolean detect,
      CoverageRules coverage) {
    String version = keyTermsVersion(rules, detect);
    if (coverage.negation()) {
      version = LANGUAGE_CORRECTOR_VERSION.equals(version)
          ? NEGATION_CORRECTOR_VERSION : version + "-neg";
    }
    return coverage.weights().isEmpty() ? version : version + "-weighted";
  }

  // v1, v2 y v5 solo con sus valores; otra combinación lleva los suyos en la
  // versión, para no mezclar reglas distintas al auditar por versión. v5 es
  // v2 con el idioma detectado, el stemmer y el enunciado condicional; sin
  // este último suma -nocov.
  private static String keyTermsVersion(KeyTermsRules rules, boolean detect) {
    if (!detect && rules.equals(
        KeyTermsRules.legacy(rules.maxFragmentTerms(), rules.statementTermsFirst()))) {
      return LEGACY_CORRECTOR_VERSION;
    }
    String base = detect ? LANGUAGE_CORRECTOR_VERSION : CORRECTOR_VERSION;
    boolean noCoverage = detect && rules.excludeStatementTerms() && !rules.statementTermsWhenCovered();
    if (rules.materialTermsWithReference() == 0 && rules.excludeStatementTerms() && !noCoverage) {
      return base;
    }
    return base + "-custom-m" + rules.materialTermsWithReference()
        + (rules.excludeStatementTerms() ? "-nostmt" : "-stmt") + (noCoverage ? "-nocov" : "");
  }

  // La misma clave con otro cuerpo es un error del llamador; con el pedido
  // original todavía en curso, un reintento prematuro.
  private Optional<JsonNode> reserve(CallerIdentity owner, UUID key, String fingerprint) {
    try {
      return idempotency.replay(OPERATION, owner, key, fingerprint);
    } catch (CodedException exception) {
      // Cualquier otra falla codificada es un error real y sigue su camino.
      if (CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED.equals(exception.code())) {
        throw new IdempotencyKeyReusedException(exception);
      }
      if (CatalogCodes.LLM_REQUEST_IN_PROGRESS.equals(exception.code())) {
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

  // El fingerprint ve teacher_context como el validador: recortada, y en
  // blanco o con la IA apagada no cuenta (contrato 4.71.0). Sin ella, el
  // JSON queda igual que antes por el NON_EMPTY del componente. Lo mismo
  // con penalties (4.80.0): ausentes o vacías, el JSON no cambia.
  private static OpenAnswerCorrectionCommand canonical(OpenAnswerCorrectionCommand command,
      ValidCorrection valid) {
    return new OpenAnswerCorrectionCommand(command.courseCohortId(), command.questionStatement(),
        command.studentAnswer(), command.referenceAnswer(), command.origin(), command.tolerance(),
        command.gradingInstructions(), command.rubricRef(), command.criteria(), command.aiCorrection(),
        valid.teacherContext(), command.penalties());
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
            "suspect_answer", Boolean.toString(result.suspectAnswer()),
            "ai_outcome", result.aiOutcome().name())
        .increment();
    if (LOG.isInfoEnabled()) {
      // Nunca la justificación ni la rúbrica: son solo para el docente.
      LOG.info(
          "Corrección de pregunta abierta request_id={} path={} review_reason={} reference_kind={}"
              + " suspect_answer={} ai_outcome={}",
          requestId,
          result.path(),
          result.verdict().reason(),
          result.referenceKind(),
          result.suspectAnswer(),
          result.aiOutcome());
    }
  }
}
