package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * LLM-EP12-H02 · plazo: todo el camino con IA corre dentro de un plazo. El juez usa lo que dejó la
 * similitud y, si no alcanza para su mínimo, no se lo llama: queda el resultado sin IA con
 * needs_review. Para la prueba: 10 s de plazo, con 8 s de mínimo para el juez, y una similitud
 * que tarda 3 s. Los márgenes son amplios para que un CI cargado no cambie el resultado.
 */
@TestPropertySource(properties = {
  "llm.open-answer.ai.deadline=10s",
  "llm.open-answer.ai.judge-min-time=8s"
})
class OpenAnswerAiDeadlineIT extends AbstractOpenAnswerGraderIT {

  private static final String GRADER_FUNCTION = ModelFunction.OPEN_ANSWER_GRADER.name();

  // La similitud se come el plazo: el juez no se llama y la respuesta queda para el docente.
  @Test
  void whenTheSimilarityLeavesTooLittleTimeTheJudgeIsNotCalled() throws Exception {
    var seen = new AtomicReference<Duration>();
    when(similarity.similarity(anyString(), anyList(), any())).thenAnswer(invocation -> {
      seen.set(invocation.<OperationDeadline>getArgument(2).remaining());
      Thread.sleep(Duration.ofSeconds(3));
      return GRAY;
    });

    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"));

    assertThat(seen.get()).isLessThanOrEqualTo(Duration.ofSeconds(10)).isPositive();
    assertThat(graderCalls(GRADER_FUNCTION)).as("el juez no se llamó").isZero();
  }

  // Con tiempo suficiente, el juez sí se llama dentro del mismo plazo.
  @Test
  void withEnoughTimeLeftTheJudgeIsCalled() throws Exception {
    when(similarity.similarity(anyString(), anyList(), any())).thenReturn(GRAY);

    mvc.perform(correction(PARAPHRASE)).andExpect(status().isOk());

    assertThat(graderCalls(GRADER_FUNCTION)).as("el juez pasó por el AI Gateway").isEqualTo(1);
  }
}
