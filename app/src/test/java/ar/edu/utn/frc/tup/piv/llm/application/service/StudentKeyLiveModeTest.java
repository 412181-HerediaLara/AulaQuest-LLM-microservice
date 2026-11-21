package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** T1.7: la tabla completa del modo efectivo; solo STUDENT_ONLY con un curso STUDENT_THEN_SYSTEM afloja. */
class StudentKeyLiveModeTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final String[] FROZEN = {"SYSTEM_ONLY", "STUDENT_THEN_SYSTEM", "STUDENT_ONLY"};
  private static final String[] LIVE = {"SYSTEM_ONLY", "STUDENT_THEN_SYSTEM", "STUDENT_ONLY"};

  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final StudentKeyLiveMode liveMode = new StudentKeyLiveMode(policies);

  private void course(String mode) {
    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.of(new Policy(ORGANIZATION, COURSE, mode,
        "SYSTEM_ONLY", List.of(), UUID.randomUUID(), Instant.EPOCH, List.of())));
  }

  @Test
  void theFullTableOnlyRelaxesStudentOnlyOnAFallbackCourse() {
    for (String frozen : FROZEN) {
      for (String live : LIVE) {
        course(live);
        String expected = "STUDENT_ONLY".equals(frozen) && "STUDENT_THEN_SYSTEM".equals(live)
            ? "STUDENT_THEN_SYSTEM" : frozen;
        assertThat(liveMode.effective(ORGANIZATION, COURSE, frozen))
            .as(frozen + " / " + live).isEqualTo(expected);
      }
      when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.empty());
      assertThat(liveMode.effective(ORGANIZATION, COURSE, frozen)).as(frozen + " / none")
          .isEqualTo(frozen);
    }
  }

  @Test
  void nullsKeepTheFrozenModeWithoutReadingAnything() {
    course("STUDENT_THEN_SYSTEM");
    assertThat(liveMode.effective(null, COURSE, "STUDENT_ONLY")).isEqualTo("STUDENT_ONLY");
    assertThat(liveMode.effective(ORGANIZATION, null, "STUDENT_ONLY")).isEqualTo("STUDENT_ONLY");
    assertThat(liveMode.effective(ORGANIZATION, COURSE, null)).isNull();
  }
}
