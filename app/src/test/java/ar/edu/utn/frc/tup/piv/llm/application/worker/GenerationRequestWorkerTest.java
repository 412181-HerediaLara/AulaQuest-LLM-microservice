package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobRunner;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

class GenerationRequestWorkerTest {

  @Test
  void eachTickProcessesOneRequest() {
    var runner = mock(GenerationJobRunner.class);

    new GenerationRequestWorker(runner).dispatch();

    verify(runner).runNext();
  }

  /**
   * Without an initial delay Spring runs the first tick the moment the context starts. The ITs set a one hour
   * poll delay to turn the background worker off and drive the queue by hand, but that first tick still fired and
   * could take the very request a test had just created (GenerationRequestIT failed now and then, and passed
   * alone). The first pass must wait one full poll delay, like the moderation queue worker does.
   */
  @Test
  void theFirstPassWaitsAFullPollDelayInsteadOfRunningWhenTheContextStarts() throws NoSuchMethodException {
    Scheduled schedule = GenerationRequestWorker.class.getMethod("dispatch").getAnnotation(Scheduled.class);

    assertThat(schedule.initialDelayString()).isNotBlank().isEqualTo(schedule.fixedDelayString());
  }
}
