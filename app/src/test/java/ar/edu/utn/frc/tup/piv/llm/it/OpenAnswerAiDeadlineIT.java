package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * LLM-EP12-H02 · plazo: todo el camino con IA corre dentro de un plazo. El juez usa lo que dejó la
 * similitud y, si no alcanza para su mínimo, no se lo llama: queda el resultado sin IA con
 * needs_review. Para la prueba: 2 s de plazo, con 1,5 s de mínimo para el juez, y una similitud
 * que tarda 600 ms. El sleep es una cota inferior, así que un CI cargado solo deja menos tiempo y
 * el juez sigue sin llamarse; con la similitud instantánea sobra 0,5 s para llamarlo.
 */
@TestPropertySource(properties = {
  "llm.open-answer.ai.deadline=2s",
  "llm.open-answer.ai.timeout=2s",
  "llm.open-answer.ai.judge-min-time=1500ms"
})
class OpenAnswerAiDeadlineIT extends AbstractOpenAnswerGraderIT {

  private static final String GRADER_FUNCTION = ModelFunction.OPEN_ANSWER_GRADER.name();

  // Una consulta lenta del modo del curso se come el plazo: el modelo no se llama, es una falla
  // (UNAVAILABLE) y la respuesta queda para el docente.
  @Test
  void whenTheCourseLookupLeavesTooLittleTimeTheModelIsNotCalled() throws Exception {
    var request = correction(PARAPHRASE);
    var lookedUp = new AtomicReference<Boolean>(false);
    when(modes.modeOf(any())).thenAnswer(invocation -> {
      lookedUp.set(true);
      Thread.sleep(Duration.ofMillis(600));
      return CourseAiMode.AI_ENABLED;
    });

    mvc.perform(request)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.correct").value(false))
        .andExpect(jsonPath("$.needs_review").value(true))
        .andExpect(jsonPath("$.review_reason").value("PARTIAL_COVERAGE"))
        .andExpect(jsonPath("$.correction_path").value("NO_AI"))
        .andExpect(jsonPath("$.ai_outcome").value("UNAVAILABLE"));

    assertThat(lookedUp.get()).isTrue();
    assertThat(graderCalls(GRADER_FUNCTION)).as("el modelo no se llamó").isZero();
  }

  // Con tiempo suficiente, el modelo sí se llama dentro del mismo plazo.
  @Test
  void withEnoughTimeLeftTheModelIsCalled() throws Exception {
    mvc.perform(correction(PARAPHRASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.ai_outcome").value("APPLIED"));

    assertThat(graderCalls(GRADER_FUNCTION)).as("la evaluación pasó por el AI Gateway").isEqualTo(1);
  }
}
