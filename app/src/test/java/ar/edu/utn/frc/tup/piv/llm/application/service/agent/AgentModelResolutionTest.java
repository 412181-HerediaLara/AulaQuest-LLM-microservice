package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Since V276 the agent never borrows the tutor function: with or without a model of its own, the call
 * goes out as AGENT and the AI Gateway decides whether it can be served. */
class AgentModelResolutionTest {
  private final AgentModelResolution resolution = new AgentModelResolution();

  @Test
  void aCourseAlwaysResolvesToTheAgentFunction() {
    assertThat(resolution.functionFor(UUID.randomUUID())).isEqualTo(ModelFunction.AGENT);
  }

  @Test
  void twoCoursesNeverResolveToTheTutorFunction() {
    assertThat(resolution.functionFor(UUID.randomUUID())).isNotEqualTo(ModelFunction.TUTOR);
    assertThat(resolution.functionFor(UUID.randomUUID())).isNotEqualTo(ModelFunction.TUTOR);
  }

  @Test
  void aNullCourseStillResolvesToTheAgentFunction() {
    assertThat(resolution.functionFor(null)).isEqualTo(ModelFunction.AGENT);
  }
}
