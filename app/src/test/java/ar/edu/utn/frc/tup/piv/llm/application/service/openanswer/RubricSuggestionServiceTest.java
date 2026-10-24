package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerRubricSuggesterPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.InvalidCorrectionRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricAssistantDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricSuggestion;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** Caso de uso del asistente de rúbricas (L5). */
class RubricSuggestionServiceTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final RubricSuggestion SUGGESTION =
      new RubricSuggestion("Correcta si define X.", "Sumé puntaje parcial.", "m", "v1");
  private static final OpenAnswerAiProperties AI_ON = new OpenAnswerAiProperties(
      true, Duration.ofSeconds(8), Duration.ofSeconds(15), Duration.ofSeconds(2), null);
  private static final OpenAnswerAiProperties AI_OFF = new OpenAnswerAiProperties(
      false, Duration.ofSeconds(8), Duration.ofSeconds(15), Duration.ofSeconds(2), null);

  private final OpenAnswerRubricSuggesterPort model = mock(OpenAnswerRubricSuggesterPort.class);
  private final CallerIdentity teacher = CallerIdentity.ofUser(TEACHER, "req-1", null);

  @SuppressWarnings("unchecked")
  private RubricSuggestionService service(OpenAnswerRubricSuggesterPort port,
      OpenAnswerAiProperties ai) {
    ObjectProvider<OpenAnswerRubricSuggesterPort> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(port);
    return new RubricSuggestionService(provider, ai, () -> 0L);
  }

  private static RubricSuggestionService.Command command(String statement, String rubric,
      String reference) {
    return new RubricSuggestionService.Command(statement, rubric, reference);
  }

  @Test
  void suggestsInsideTheGeneratorScopeOfTheCourseAndTeacher() {
    var scope = new AtomicReference<ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution>();
    when(model.suggest(eq("¿Qué es X?"), eq("Correcta si nombra X."), eq("X es."), any()))
        .thenAnswer(invocation -> {
          scope.set(AiCallScope.current());
          assertThat(invocation.<ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline>
              getArgument(3).remaining()).isEqualTo(Duration.ofSeconds(15));
          return SUGGESTION;
        });

    var suggestion = service(model, AI_ON)
        .suggest(COURSE, command("¿Qué es X?", "Correcta si nombra X.", "X es."), teacher);

    assertThat(suggestion).isEqualTo(SUGGESTION);
    assertThat(scope.get().domain()).isEqualTo(AiCallDomain.GENERATOR);
    assertThat(scope.get().courseCohortId()).isEqualTo(COURSE);
    assertThat(scope.get().userId()).isEqualTo(TEACHER);
  }

  @Test
  void anInvalidRequestIsRejectedWithEveryReasonAndWithoutCallingTheModel() {
    var service = service(model, AI_ON);

    assertThatThrownBy(() -> service.suggest(COURSE,
            command(" ", "x".repeat(CorrectionCommandValidator.GRADING_INSTRUCTIONS_MAX_CHARS + 1),
                "y".repeat(CorrectionCommandValidator.REFERENCE_MAX_CHARS + 1)), teacher))
        .isInstanceOfSatisfying(InvalidCorrectionRequestException.class, invalid -> {
          assertThat(invalid.getMessage()).contains("sugerencia de rúbrica");
          assertThat(invalid.violations()).containsExactly(
              "question_statement es obligatorio",
              "grading_instructions supera los 4000 caracteres",
              "reference_answer supera los 2000 caracteres");
        });
    assertThatThrownBy(() -> service.suggest(COURSE,
            command("z".repeat(CorrectionCommandValidator.STATEMENT_MAX_CHARS + 1), null, null), teacher))
        .isInstanceOfSatisfying(InvalidCorrectionRequestException.class,
            invalid -> assertThat(invalid.violations())
                .containsExactly("question_statement supera los 2000 caracteres"));
    assertThatThrownBy(() -> service.suggest(COURSE, command(null, null, null), teacher))
        .isInstanceOf(InvalidCorrectionRequestException.class);
    verify(model, never()).suggest(anyString(), any(), any(), any());
  }

  @Test
  void withTheAiPathOffThereIsNoAssistanceAndNoCall() {
    assertThatThrownBy(() -> service(model, AI_OFF).suggest(COURSE, command("s", null, null), teacher))
        .isInstanceOf(RubricAssistantDisabledException.class);
    assertThatThrownBy(() -> service(null, AI_ON).suggest(COURSE, command("s", null, null), teacher))
        .isInstanceOf(RubricAssistantDisabledException.class);
    verify(model, never()).suggest(anyString(), any(), any(), any());
  }

  @Test
  void aCourseWithoutAiOrAnExhaustedBudgetKeepTheirOwnAnswer() {
    when(model.suggest(anyString(), any(), any(), any()))
        .thenThrow(new CourseAiDisabledException(COURSE, AiCallDomain.GENERATOR));
    assertThatThrownBy(() -> service(model, AI_ON).suggest(COURSE, command("s", null, null), teacher))
        .isInstanceOf(CourseAiDisabledException.class);

    var budget = mock(OpenAnswerRubricSuggesterPort.class);
    when(budget.suggest(anyString(), any(), any(), any()))
        .thenThrow(new BudgetExceededException(ModelFunction.GENERATOR, "cuota agotada"));
    assertThatThrownBy(() -> service(budget, AI_ON).suggest(COURSE, command("s", null, null), teacher))
        .isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void anyOtherModelFailureIsAnUnavailableAssistantWithoutDetails() {
    for (RuntimeException failure : new RuntimeException[] {
        new ModelTimeoutException("superó 8000ms"),
        new InvalidModelResponseException("formato"),
        new IllegalStateException("La función generator no tiene modelo habilitado")}) {
      var failing = mock(OpenAnswerRubricSuggesterPort.class);
      when(failing.suggest(anyString(), any(), any(), any())).thenThrow(failure);

      assertThatThrownBy(() -> service(failing, AI_ON).suggest(COURSE, command("s", null, null), teacher))
          .isInstanceOfSatisfying(CodedException.class, coded -> {
            assertThat(coded.code()).isEqualTo(CatalogCodes.SERVICE_UNAVAILABLE);
            assertThat(coded.getMessage()).doesNotContain("generator").doesNotContain("8000");
          });
    }
  }
}
