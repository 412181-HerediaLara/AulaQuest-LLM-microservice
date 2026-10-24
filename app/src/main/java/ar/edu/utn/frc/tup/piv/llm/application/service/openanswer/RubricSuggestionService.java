package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerRubricSuggesterPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.InvalidCorrectionRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricAssistantDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricSuggestion;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Asistente de rúbricas del corrector (L5): sugiere una rúbrica en el mismo
 * pedido, con el plazo del camino con IA. Solo propone: no guarda nada. */
@Service
@OpenAnswerCorrectionEnabled
public class RubricSuggestionService {

  /** Log sin textos del docente. */
  private static final Logger LOG = LoggerFactory.getLogger(RubricSuggestionService.class);

  /** Dependencia que se informa en el 503. */
  private static final String DEPENDENCY = "llm_provider";

  /** Modelo del asistente; solo existe con el camino con IA encendido. */
  private final ObjectProvider<OpenAnswerRubricSuggesterPort> suggester;

  /** Plazo y tope por intento del camino con IA. */
  private final OpenAnswerAiProperties ai;

  /** Reloj monotónico del plazo, en nanos. */
  private final LongSupplier ticker;

  /** @param suggesterParam modelo del asistente, si el camino con IA está encendido
   * @param aiParam plazo y tope por intento */
  @Autowired
  public RubricSuggestionService(ObjectProvider<OpenAnswerRubricSuggesterPort> suggesterParam,
      OpenAnswerAiProperties aiParam) {
    this(suggesterParam, aiParam, System::nanoTime);
  }

  RubricSuggestionService(ObjectProvider<OpenAnswerRubricSuggesterPort> suggesterParam,
      OpenAnswerAiProperties aiParam, LongSupplier tickerParam) {
    this.suggester = suggesterParam;
    this.ai = aiParam;
    this.ticker = tickerParam;
  }

  // Errores: 400 si un texto no cumple las reglas, 409 si el curso no usa IA
  // o el camino con IA está apagado (con un detalle distinto en cada caso),
  // 429 con la cuota agotada y 503 sin detalles si el modelo no respondió a
  // tiempo o con el formato pedido.
  /** @param courseCohortId curso de la pregunta
   * @param command textos del docente
   * @param actor docente que la pide, ya autorizado en el curso
   * @return la rúbrica sugerida */
  public RubricSuggestion suggest(UUID courseCohortId, Command command, CallerIdentity actor) {
    validate(command);
    OpenAnswerRubricSuggesterPort model = ai.enabled() ? suggester.getIfAvailable() : null;
    if (model == null) {
      throw new RubricAssistantDisabledException();
    }
    var attribution = new AiCallAttribution(
        AiCallDomain.GENERATOR, courseCohortId, actor.delegatedUserId());
    var deadline = AiPathDeadline.start(ai.deadline(), ticker);
    try {
      return AiCallScope.with(attribution, () -> model.suggest(command.questionStatement(),
          command.gradingInstructions(), command.referenceAnswer(), deadline));
    } catch (RuntimeException failure) {
      throw translated(courseCohortId, failure);
    }
  }

  // Curso sin IA (409) y cuota agotada (429) conservan su respuesta; el
  // resto es un 503 sin detalles, y la causa solo va al log.
  private static RuntimeException translated(UUID courseCohortId, RuntimeException failure) {
    return switch (failure) {
      case CourseAiDisabledException disabled -> disabled;
      case BudgetExceededException exhausted -> exhausted;
      default -> {
        LOG.warn("Sugerencia de rúbrica no disponible [course={}, causa={}]",
            courseCohortId, failure.getClass().getSimpleName());
        yield CatalogCodes.unavailable(
            "El asistente de rúbricas no está disponible. Probá de nuevo o escribí la rúbrica.",
            DEPENDENCY, failure);
      }
    };
  }

  private static void validate(Command command) {
    List<String> violations = new ArrayList<>();
    String statement = command.questionStatement();
    if (statement == null || statement.isBlank()) {
      violations.add("question_statement es obligatorio");
    } else if (statement.length() > CorrectionCommandValidator.STATEMENT_MAX_CHARS) {
      violations.add("question_statement supera los "
          + CorrectionCommandValidator.STATEMENT_MAX_CHARS + " caracteres");
    }
    tooLong(command.gradingInstructions(), "grading_instructions",
        CorrectionCommandValidator.GRADING_INSTRUCTIONS_MAX_CHARS, violations);
    tooLong(command.referenceAnswer(), "reference_answer",
        CorrectionCommandValidator.REFERENCE_MAX_CHARS, violations);
    if (!violations.isEmpty()) {
      throw new InvalidCorrectionRequestException(
          "El pedido de sugerencia de rúbrica no es válido", violations);
    }
  }

  private static void tooLong(String text, String field, int max, List<String> violations) {
    if (text != null && text.length() > max) {
      violations.add(field + " supera los " + max + " caracteres");
    }
  }

  /** @param questionStatement enunciado de la pregunta, obligatorio
   * @param gradingInstructions rúbrica que ya escribió el docente, opcional
   * @param referenceAnswer respuesta modelo, opcional */
  public record Command(String questionStatement, String gradingInstructions,
      String referenceAnswer) { }
}
