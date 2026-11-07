package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La regla de admisión es una sola para el endpoint HTTP y el consumidor de
 * eventos: rol, curso con IA y agente habilitado, en ese orden. */
class MentionAdmissionPolicyTest {
  private static final UUID COURSE = UUID.randomUUID();

  private final AgentEnablementService enablement = mock(AgentEnablementService.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);

  @Test
  void aPersonInACourseWithAiAndTheAgentOnIsAdmitted() {
    when(guard.allows(COURSE)).thenReturn(true);
    when(enablement.mentionsEnabled(COURSE)).thenReturn(true);
    var policy = new MentionAdmissionPolicy(enablement, guard);

    assertThat(policy.decide(" student ", COURSE)).isEqualTo(MentionAdmissionPolicy.Decision.ADMIT);
    assertThat(policy.decide("TEACHER", COURSE)).isEqualTo(MentionAdmissionPolicy.Decision.ADMIT);
  }

  @Test
  void aRoleThatIsNotAPersonIsDroppedBeforeTouchingTheCourse() {
    var policy = new MentionAdmissionPolicy(enablement, guard);

    assertThat(policy.decide("bot", COURSE)).isEqualTo(MentionAdmissionPolicy.Decision.DROP_ROLE);
    assertThat(policy.decide(null, COURSE)).isEqualTo(MentionAdmissionPolicy.Decision.DROP_ROLE);
    assertThat(policy.decide("", COURSE)).isEqualTo(MentionAdmissionPolicy.Decision.DROP_ROLE);
  }

  @Test
  void aCourseWithoutAiOrWithTheAgentOffIsNotAdmitted() {
    when(guard.allows(COURSE)).thenReturn(false);
    var policy = new MentionAdmissionPolicy(enablement, guard);
    assertThat(policy.decide("student", COURSE)).isEqualTo(MentionAdmissionPolicy.Decision.AI_DISABLED);

    when(guard.allows(COURSE)).thenReturn(true);
    when(enablement.mentionsEnabled(COURSE)).thenReturn(false);
    assertThat(policy.decide("student", COURSE)).isEqualTo(MentionAdmissionPolicy.Decision.COURSE_DISABLED);
  }
}
