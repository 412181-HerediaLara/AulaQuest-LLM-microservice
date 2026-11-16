package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CorrectionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriteria;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalties;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.ReviewReason;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

// NOT_APPLIED: camino apagado, curso sin IA o respuesta sospechosa.
// UNAVAILABLE: proveedor, plazo, salida inválida, bolsa o cuota agotadas, o
// modo del curso sin confirmar. En los dos queda el resultado sin IA.
/**
 * Camino con IA del corrector (registro 2026-10-23): en un curso con IA toda
 * respuesta se evalúa con la rúbrica del docente, y siempre dice qué pasó con
 * la IA ({@link AiOutcome}).
 */
@Service
@OpenAnswerCorrectionEnabled
public class AiCorrectionRefiner {

  /** Registro de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(AiCorrectionRefiner.class);

  /** Modo de IA del curso. */
  private final CourseAiModePort modes;

  /** Modelo que evalúa con la rúbrica; solo existe con el camino encendido. */
  private final ObjectProvider<OpenAnswerJudgePort> judge;

  /** Interruptor, plazo y mínimos del camino con IA. */
  private final OpenAnswerAiProperties properties;

  /** Corte por bolsa del curso agotada (L7). */
  private final CourseBudgetGate budget;

  /** Reloj del plazo. */
  private final LongSupplier ticker;

  /** @param modesParam modo de IA del curso
   * @param judgeParam modelo que evalúa con la rúbrica
   * @param propertiesParam configuración del camino con IA
   * @param budgetsParam bolsas de los cursos
   * @param consumptionParam consumo de los cursos */
  @Autowired
  public AiCorrectionRefiner(
      CourseAiModePort modesParam,
      ObjectProvider<OpenAnswerJudgePort> judgeParam,
      OpenAnswerAiProperties propertiesParam,
      CourseBudgetPort budgetsParam,
      AiConsumptionQueryPort consumptionParam) {
    // La misma compuerta del evaluador (US #7901), con el interruptor del
    // corrector.
    this(modesParam, judgeParam, propertiesParam, new CourseBudgetGate(
        modesParam, budgetsParam, consumptionParam, propertiesParam.courseBudgetEnabled()),
        System::nanoTime);
  }

  AiCorrectionRefiner(
      CourseAiModePort modesParam,
      ObjectProvider<OpenAnswerJudgePort> judgeParam,
      OpenAnswerAiProperties propertiesParam,
      CourseBudgetGate budgetParam,
      LongSupplier tickerParam) {
    this.modes = modesParam;
    this.judge = judgeParam;
    this.properties = propertiesParam;
    this.budget = budgetParam;
    this.ticker = tickerParam;
  }

  /** @param question la pregunta, la rúbrica y la respuesta ya validadas
   * @param base el resultado sin IA, con la cobertura para el docente
   * @return qué pasó con la IA y, si corrigió, su sugerencia y su evaluación */
  public AiRefinement refine(AiQuestion question, CorrectionVerdict base) {
    if (!properties.enabled() || question.suspectAnswer()) {
      return AiRefinement.notApplied();
    }
    // El plazo corre desde acá: la consulta del modo del curso y la de la bolsa
    // también cuentan para quedar debajo del corte del API Gateway.
    var deadline = AiPathDeadline.start(properties.deadline(), ticker);
    try {
      CourseAiMode mode = modes.modeOf(question.courseCohortId());
      if (mode == CourseAiMode.NO_AI) {
        return AiRefinement.notApplied();
      }
      // Sin dato del curso no se sabe si usa IA: es una falla, no una decisión.
      // La bolsa va última: solo se suma el consumo cuando de verdad se iba a
      // gastar.
      if (!mode.allowsAiSpend()) {
        return AiRefinement.unavailable();
      }
      // La bolsa del curso es de las keys de la plataforma: agotada, solo sirve
      // la key personal del docente, sin caer a la del sistema.
      boolean exhausted = budget.exhausted(question.courseCohortId());
      if (deadline.remaining().compareTo(properties.judgeMinTime()) < 0) {
        // Un modelo que no llega a responder igual gasta: mejor no llamarlo.
        return AiRefinement.unavailable();
      }
      RubricEvaluation evaluation = AiCallScope.with(
          new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, question.courseCohortId(), null),
          () -> question.criteria() == null
              ? evaluate(question, exhausted, deadline)
              : evaluateCriteria(question, exhausted, deadline));
      if (evaluation == null) {
        return AiRefinement.unavailable();
      }
      return AiRefinement.applied(verdictOf(evaluation, base), evaluation);
    } catch (AiCorrectionUnavailableException unavailable) {
      LOG.warn("Corrección con IA no disponible, queda la sugerencia sin IA: {}",
          unavailable.getMessage());
      return AiRefinement.unavailable(unavailable.unavailableReason());
    } catch (RuntimeException unexpected) {
      // Una falla que un adaptador no envolvió tampoco llega como 500; de
      // ella solo se registra el tipo.
      LOG.warn("Falla inesperada en la corrección con IA, queda la sugerencia sin IA: {}",
          unexpected.getClass().getSimpleName());
      return AiRefinement.unavailable();
    }
  }

  // Rúbrica de un solo texto (registro 2026-10-23). Con la bolsa agotada solo
  // sirve la key personal; sin ella, null es UNAVAILABLE.
  private RubricEvaluation evaluate(AiQuestion question, boolean exhausted, OperationDeadline deadline) {
    OpenAnswerJudgePort model = judgeFor(question);
    return exhausted
        ? model.evaluateWithPersonalKey(question.statement(), question.gradingInstructions(),
            question.references(), question.studentAnswer(), deadline).orElse(null)
        : model.evaluate(question.statement(), question.gradingInstructions(),
            question.references(), question.studentAnswer(), deadline);
  }

  // Rúbrica con criterios (registro 2026-10-31), con la misma regla de la bolsa.
  private RubricEvaluation evaluateCriteria(AiQuestion question, boolean exhausted,
      OperationDeadline deadline) {
    OpenAnswerJudgePort model = judgeFor(question);
    var rubric = new OpenAnswerJudgePort.CriteriaRubric(question.gradingInstructions(), question.criteria());
    return exhausted
        ? model.evaluateCriteriaWithPersonalKey(question.statement(), rubric, question.references(),
            question.studentAnswer(), deadline).orElse(null)
        : model.evaluateCriteria(question.statement(), rubric, question.references(),
            question.studentAnswer(), deadline);
  }

  // Sin aclaración del docente ni penalizaciones, el mismo juez de siempre:
  // el prompt no cambia.
  private OpenAnswerJudgePort judgeFor(AiQuestion question) {
    OpenAnswerJudgePort model = judge.getObject();
    if (question.teacherContext() != null) {
      model = model.withTeacherContext(question.teacherContext());
    }
    return question.penalties() == null ? model : model.withPenalties(question.penalties());
  }

  // El docente confirma siempre (D3); la cobertura sin IA queda para él.
  private static CorrectionVerdict verdictOf(RubricEvaluation evaluation, CorrectionVerdict base) {
    return new CorrectionVerdict(evaluation.correct(), true,
        evaluation.correct() ? ReviewReason.RUBRIC_MET : ReviewReason.RUBRIC_NOT_MET,
        base.coverage(), base.matchedTerms(), base.missingTerms());
  }

  // Lo que necesita el camino con IA de un pedido ya validado.
  // `//` y no Javadoc: PMD CommentSize topa el Javadoc en 6 líneas.
  // - courseCohortId: cohorte de la ruta; statement: enunciado.
  // - gradingInstructions: rúbrica del docente (con criterios, instrucción
  //   general), o null para la predefinida.
  // - references: material de referencia; puede estar vacío.
  // - studentAnswer: respuesta del alumno; suspectAnswer: si parece traer
  //   instrucciones a un modelo.
  // - criteria: criterios con peso, o null si la rúbrica es un solo texto.
  // - teacherContext: aclaración del docente, o null; es dato, como la rúbrica.
  // - penalties: penalizaciones, o null si la pregunta no las tiene (2026-11-12).
  public record AiQuestion(
      UUID courseCohortId,
      String statement,
      String gradingInstructions,
      List<String> references,
      String studentAnswer,
      boolean suspectAnswer,
      GradingCriteria criteria,
      String teacherContext,
      GradingPenalties penalties) {

    /** Copia el material. */
    public AiQuestion {
      references = List.copyOf(references);
    }
  }

  // Resultado del camino con IA. verdict y evaluation solo vienen con APPLIED.
  /** @param outcome qué pasó con la IA
   * @param verdict la sugerencia con la rúbrica, o null
   * @param evaluation la evaluación del modelo, o null
   * @param unavailableReason motivo de política con UNAVAILABLE, o null */
  public record AiRefinement(AiOutcome outcome, CorrectionVerdict verdict, RubricEvaluation evaluation,
      String unavailableReason) {

    /** Sin motivo de política.
     * @param outcomeParam qué pasó con la IA
     * @param verdictParam la sugerencia con la rúbrica, o null
     * @param evaluationParam la evaluación del modelo, o null */
    public AiRefinement(AiOutcome outcomeParam, CorrectionVerdict verdictParam, RubricEvaluation evaluationParam) {
      this(outcomeParam, verdictParam, evaluationParam, null);
    }

    /** Exige la sugerencia y la evaluación solo cuando la IA corrigió.
     * @throws IllegalArgumentException si no coinciden con el resultado */
    public AiRefinement {
      Objects.requireNonNull(outcome, "outcome");
      boolean applied = outcome == AiOutcome.APPLIED;
      if (applied != (verdict != null) || applied != (evaluation != null)) {
        throw new IllegalArgumentException("Solo una corrección con IA trae sugerencia y evaluación");
      }
      if (unavailableReason != null && outcome != AiOutcome.UNAVAILABLE) {
        throw new IllegalArgumentException("Solo una IA no disponible trae su motivo");
      }
    }

    /** @return la IA no correspondía */
    static AiRefinement notApplied() {
      return new AiRefinement(AiOutcome.NOT_APPLIED, null, null);
    }

    /** @return la IA debía corregir y no pudo */
    static AiRefinement unavailable() {
      return unavailable(null);
    }

    /** @param reason motivo de política que cortó la IA, o null
     * @return la IA debía corregir y no pudo */
    static AiRefinement unavailable(String reason) {
      return new AiRefinement(AiOutcome.UNAVAILABLE, null, null, reason);
    }

    /** @param verdict la sugerencia con la rúbrica
     * @param evaluation la evaluación del modelo
     * @return la IA corrigió */
    static AiRefinement applied(CorrectionVerdict verdict, RubricEvaluation evaluation) {
      return new AiRefinement(AiOutcome.APPLIED, verdict, evaluation);
    }
  }
}
