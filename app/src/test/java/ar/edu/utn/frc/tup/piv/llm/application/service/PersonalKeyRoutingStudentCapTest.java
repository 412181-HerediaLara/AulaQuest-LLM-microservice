package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Settings;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyState;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tope por alumno de la activación (decisión 9, C6): con tope propio manda ese y se mide por período;
 * sin él rige la asignación del curso, como antes. */
class PersonalKeyRoutingStudentCapTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  // Martes 2026-11-10.
  private static final Instant NOW = Instant.parse("2026-11-10T15:30:00Z");
  private static final Instant MONTH_START = Instant.parse("2026-11-01T00:00:00Z");
  private static final Instant WEEK_START = Instant.parse("2026-11-09T00:00:00Z");
  private static final AiCallAttribution TUTOR = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT);

  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final PersonalKeyRouting routing = new PersonalKeyRouting(activations, organization());

  @BeforeEach
  void fixedClock() {
    routing.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void withItsOwnCapTheStudentIsCutWhenTheMonthSpendReachesIt() {
    givenCap("2.00", "MONTH");
    when(activations.personalKeySpend(COURSE, STUDENT, MONTH_START)).thenReturn(new BigDecimal("1.99"));
    assertThat(routing.inspect(PersonalKeyUse.TUTOR, TUTOR).state()).isEqualTo(KeyState.USABLE);

    when(activations.personalKeySpend(COURSE, STUDENT, MONTH_START)).thenReturn(new BigDecimal("2.00"));
    assertThat(routing.inspect(PersonalKeyUse.TUTOR, TUTOR).state()).isEqualTo(KeyState.STUDENT_CAP);
    assertThat(routing.tutor(TUTOR)).isEmpty();
  }

  @Test
  void theWeekStartsOnMondayAndTheCourseCapCountsEverything() {
    givenCap("1.00", "WEEK");
    when(activations.personalKeySpend(COURSE, STUDENT, WEEK_START)).thenReturn(BigDecimal.ONE);
    assertThat(routing.inspect(PersonalKeyUse.TUTOR, TUTOR).state()).isEqualTo(KeyState.STUDENT_CAP);

    givenCap("1.00", "COURSE");
    when(activations.personalKeySpend(COURSE, STUDENT, null)).thenReturn(BigDecimal.ONE);
    assertThat(routing.inspect(PersonalKeyUse.TUTOR, TUTOR).state()).isEqualTo(KeyState.STUDENT_CAP);
  }

  @Test
  void anOwnCapOverridesTheCourseAllocationInBothDirections() {
    givenCap("5.00", "MONTH");
    when(activations.studentAllocation(COURSE, STUDENT)).thenReturn(Optional.of(new BigDecimal("1.00")));
    when(activations.personalKeySpend(any(), any())).thenReturn(new BigDecimal("3.00"));
    when(activations.personalKeySpend(COURSE, STUDENT, MONTH_START)).thenReturn(new BigDecimal("3.00"));

    // Gastó más que su asignación histórica pero menos que el tope propio: sigue la key del docente.
    assertThat(routing.tutor(TUTOR)).isPresent();
    verify(activations, never()).studentAllocation(COURSE, STUDENT);
  }

  @Test
  void withoutAnOwnCapTheCurrentAllocationRuleApplies() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(activation(Settings.NONE)));
    when(activations.studentAllocation(COURSE, STUDENT)).thenReturn(Optional.of(new BigDecimal("1.00")));
    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(new BigDecimal("0.40"));
    assertThat(routing.tutor(TUTOR)).isPresent();

    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(new BigDecimal("1.00"));
    assertThat(routing.tutor(TUTOR)).isEmpty();
    verify(activations, never()).personalKeySpend(eq(COURSE), eq(STUDENT), any());
  }

  @Test
  void callsWithoutStudentHaveNoStudentCap() {
    givenCap("0.00", "MONTH");

    assertThat(routing.tutor(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, null))).isPresent();
    verify(activations, never()).personalKeySpend(eq(COURSE), any(), any());
  }

  private void givenCap(String usd, String period) {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any()))
        .thenReturn(Optional.of(activation(new Settings(new BigDecimal(usd), period, "v2", NOW))));
  }

  private static Activation activation(Settings settings) {
    return new Activation(TEACHER, COURSE, PersonalKeyUse.TUTOR, new Model(new ModelDeploymentSummary(
        UUID.randomUUID(), "fake", "teacher-model", "1", "ENABLED"), false, CREDENTIAL, "Mi Groq", "ACTIVE", TEACHER),
        NOW, settings);
  }

  private static PersonalKeyOrganization organization() {
    var organization = mock(PersonalKeyOrganization.class);
    when(organization.credentialInCourseOrganization(any(), any())).thenReturn(true);
    return organization;
  }
}
