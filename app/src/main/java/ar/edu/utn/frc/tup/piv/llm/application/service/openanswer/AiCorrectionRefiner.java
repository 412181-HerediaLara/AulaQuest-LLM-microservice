package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerSimilarityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.JudgeVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReviewReason;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.SimilarityBands;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Camino con IA del corrector (LLM-EP12-H02): solo lo que las reglas sin IA
 * dejaron en duda, en un curso con IA, pasa a similitud por embeddings y, en
 * la zona gris, al modelo juez. Ante cualquier falla devuelve vacío y queda
 * el resultado sin IA, que ya sale marcado para el docente.
 */
@Service
@OpenAnswerCorrectionEnabled
public class AiCorrectionRefiner {

  /** Registro de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(AiCorrectionRefiner.class);

  /** Modo de IA del curso. */
  private final CourseAiModePort modes;

  /** Similitud por embeddings; solo existe con el camino con IA encendido. */
  private final ObjectProvider<OpenAnswerSimilarityPort> similarity;

  /** Modelo juez; solo existe con el camino con IA encendido. */
  private final ObjectProvider<OpenAnswerJudgePort> judge;

  /** Interruptor y confianza mínima del juez. */
  private final OpenAnswerAiProperties properties;

  /** Umbrales de un camino apagado: nunca se consultan. */
  private static final SimilarityBands UNUSED_BANDS = new SimilarityBands(1, 0);

  /** Umbrales de similitud, validados al arrancar con el camino encendido. */
  private final SimilarityBands bands;

  /** @param modesParam modo de IA del curso
   * @param similarityParam similitud por embeddings
   * @param judgeParam modelo juez
   * @param propertiesParam configuración del camino con IA */
  public AiCorrectionRefiner(
      CourseAiModePort modesParam,
      ObjectProvider<OpenAnswerSimilarityPort> similarityParam,
      ObjectProvider<OpenAnswerJudgePort> judgeParam,
      OpenAnswerAiProperties propertiesParam) {
    this.modes = modesParam;
    this.similarity = similarityParam;
    this.judge = judgeParam;
    this.properties = propertiesParam;
    this.bands = propertiesParam.enabled()
        ? new SimilarityBands(propertiesParam.acceptSimilarity(), propertiesParam.rejectSimilarity())
        : UNUSED_BANDS;
  }

  /** Intenta decidir con IA lo que las reglas dejaron en duda.
   * @param question pedido ya validado, con su material
   * @param base resultado sin IA
   * @return la decisión con IA, o vacío si no corresponde o la IA falló */
  public Optional<CorrectionVerdict> refine(AiQuestion question, CorrectionVerdict base) {
    if (!properties.enabled()
        || question.references().isEmpty()
        || question.suspectAnswer()
        || !isUndecided(base)
        || !modes.modeOf(question.courseCohortId()).allowsAiSpend()) {
      return Optional.empty();
    }
    try {
      return Optional.of(AiCallScope.with(
          new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, question.courseCohortId(), null),
          () -> decide(question, base)));
    } catch (AiCorrectionUnavailableException unavailable) {
      LOG.warn("Corrección con IA no disponible, queda la sugerencia sin IA: {}",
          unavailable.getMessage());
      return Optional.empty();
    } catch (RuntimeException unexpected) {
      // Una falla que un adaptador no envolvió tampoco llega como 500; de
      // ella solo se registra el tipo.
      LOG.warn("Falla inesperada en la corrección con IA, queda la sugerencia sin IA: {}",
          unexpected.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  // Cobertura completa o sin material ya están resueltas: no gastan IA.
  private static boolean isUndecided(CorrectionVerdict base) {
    return base.reason() == ReviewReason.PARTIAL_COVERAGE
        || base.reason() == ReviewReason.NO_COVERAGE;
  }

  private CorrectionVerdict decide(AiQuestion question, CorrectionVerdict base) {
    double measured = similarity.getObject()
        .similarity(question.studentAnswer(), question.references());
    return switch (bands.classify(measured)) {
      // Como acordó H01, solo el juez con confianza alta saca la respuesta de la
      // revisión: la similitud sugiere, pero el docente confirma.
      case ACCEPT -> decided(true, true, ReviewReason.SEMANTIC_MATCH, base);
      case REJECT -> decided(false, true, ReviewReason.SEMANTIC_MISMATCH, base);
      case GRAY -> judged(question, base);
    };
  }

  private CorrectionVerdict judged(AiQuestion question, CorrectionVerdict base) {
    JudgeVerdict verdict = judge.getObject()
        .judge(question.statement(), question.references(), question.studentAnswer());
    if (verdict.isConfident(properties.judgeMinConfidence())) {
      return decided(verdict.correct(), false, ReviewReason.JUDGED_CONFIDENT, base);
    }
    return decided(false, true, ReviewReason.JUDGED_LOW_CONFIDENCE, base);
  }

  private static CorrectionVerdict decided(
      boolean correct, boolean needsReview, ReviewReason reason, CorrectionVerdict base) {
    return new CorrectionVerdict(correct, needsReview, reason, base.coverage(),
        base.matchedTerms(), base.missingTerms());
  }

  // Lo que necesita el camino con IA de un pedido ya validado.
  /** @param courseCohortId cohorte de la ruta
   * @param statement enunciado de la pregunta
   * @param references textos del material de referencia
   * @param studentAnswer respuesta del alumno
   * @param suspectAnswer si la respuesta trae instrucciones a un modelo */
  public record AiQuestion(
      UUID courseCohortId,
      String statement,
      List<String> references,
      String studentAnswer,
      boolean suspectAnswer) {

    /** Copia el material. */
    public AiQuestion {
      references = List.copyOf(references);
    }
  }
}
