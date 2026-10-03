package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobRunner;
import org.junit.jupiter.api.Test;

class GenerationRequestWorkerTest {

  @Test
  void eachTickProcessesOneRequest() {
    var runner = mock(GenerationJobRunner.class);

    new GenerationRequestWorker(runner).dispatch();

    verify(runner).runNext();
  }
}
