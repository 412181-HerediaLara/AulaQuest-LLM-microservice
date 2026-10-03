package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.DetectionResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.MessageContent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.DeterministicModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDetectorPort;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Orquestador Composite con patrón Strategy y corte temprano (T5): - Ejecuta
 * detectores deterministas en secuencia: SpamDetector ->
 * CodeObfuscationDetector -> ProfanityDetector. - Corte temprano (early exit)
 * en la primera falla grave: si un detector emite FAIL, detiene inmediatamente
 * la evaluación y genera la decisión BLOCK correspondiente. - Confidencialidad
 * estricta de reglas (CA5 / CA_negativo_1): la decisión resultante nunca. */
@Component
// EP-08 H03-08: fuera de todo POST /decisions; se borra en H03-09.
@Deprecated(since = "EP-08")
public class CompositeModerationDetector implements DeterministicModerationPort {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(CompositeModerationDetector.class);
  /** Nombre del clasificador reportado en la decisión de moderación. */
  private static final String CLASSIFIER_NAME = "deterministic";

  /** Detectores deterministas a ejecutar en secuencia, con corte temprano en la
   * primera falla. */
  private final List<ModerationDetectorPort> detectors;

  /** @param spamDetector detector de spam
   * @param obfuscationDetector detector de código ofuscado
   * @param profanityDetector detector de lenguaje ofensivo */
  @org.springframework.beans.factory.annotation.Autowired
  public CompositeModerationDetector(
      SpamDetector spamDetector,
      CodeObfuscationDetector obfuscationDetector,
      ProfanityDetector profanityDetector) {
    this.detectors = List.of(spamDetector, obfuscationDetector, profanityDetector);
  }

  /** @param customDetectors detectores deterministas a ejecutar en secuencia */
  public CompositeModerationDetector(List<ModerationDetectorPort> customDetectors) {
    this.detectors = List.copyOf(customDetectors);
  }

  /** Ejecuta los detectores en secuencia con corte temprano en la primera No
   * pensado para extensión: subclases deben preservar el orden de los.
   * @param messageId identificador del mensaje
   * @param text texto a moderar
   * @param courseId identificador del curso (para umbrales específicos)
   * @return decisión de moderación (ALLOW o BLOCK) */
  @Override
  public ModerationDecision evaluate(String messageId, String text, String courseId) {
    long startTime = System.currentTimeMillis();
    MessageContent content = new MessageContent(text);
    String contentHash = content.getContentHash();

    for (ModerationDetectorPort detector : detectors) {
      DetectionResult result = detector.detect(text, courseId);

      if (result.isFailed()) {
        long totalLatency = Math.max(1, System.currentTimeMillis() - startTime);
        LOG.info(
            "Mensaje '{}' bloqueado por detector '{}' con reason_code='{}' en {} ms",
            messageId,
            detector.getName(),
            result.getReasonCode(),
            totalLatency);

        // Corte temprano: emitir BLOCK con reason_code genérico y sin
        // detalles internos (CA5 / CA_negativo_1)
        return ModerationDecision.block(
            messageId,
            classifierRun(result.getReasonCode(), totalLatency),
            contentHash,
            UUID.randomUUID());
      }
    }

    long totalLatency = Math.max(1, System.currentTimeMillis() - startTime);
    return ModerationDecision.allow(
        messageId, ModerationReasonCode.CLEAN, CLASSIFIER_NAME, totalLatency, contentHash);
  }

  private ModerationDecision.ClassifierRun classifierRun(String reasonCode, long latencyMs) {
    return new ModerationDecision.ClassifierRun(reasonCode, CLASSIFIER_NAME, latencyMs);
  }

  /** No pensado para extensión.
   * @return detectores deterministas ejecutados en secuencia, en orden */
  public List<ModerationDetectorPort> getDetectors() {
    return detectors;
  }
}
