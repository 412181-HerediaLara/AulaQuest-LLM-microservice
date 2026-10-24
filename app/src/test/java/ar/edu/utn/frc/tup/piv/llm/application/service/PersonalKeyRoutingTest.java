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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PersonalKeyRoutingTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();

  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final PersonalKeyRouting routing = new PersonalKeyRouting(activations);

  @Test
  void theGeneratorUsesTheKeyOfTheTeacherWhoAskedOnlyInTheirCourse() {
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER)).thenReturn(Optional.of(activation(PersonalKeyUse.GENERATOR, "ENABLED")));

    var candidate = routing.generator(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, TEACHER));

    assertThat(candidate).hasValueSatisfying(c -> {
      assertThat(c.credentialId()).isEqualTo(CREDENTIAL);
      assertThat(c.deployment().modelId()).isEqualTo("teacher-model");
    });
    assertThat(routing.generator(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, UUID.randomUUID()))).isEmpty();
    assertThat(routing.generator(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, TEACHER))).isEmpty();
    assertThat(routing.generator(new AiCallAttribution(AiCallDomain.GENERATOR, null, TEACHER))).isEmpty();
    assertThat(routing.generator(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, null))).isEmpty();
  }

  @Test
  void anActivationWhoseModelOrKeyWasRemovedIsNotUsed() {
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER)).thenReturn(Optional.of(activation(PersonalKeyUse.GENERATOR, "DISABLED")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(new Activation(UUID.randomUUID(), COURSE, PersonalKeyUse.TUTOR,
        model("ENABLED"), Instant.now())));

    assertThat(routing.generator(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, TEACHER))).isEmpty();
    // La key ya no es de quien la activó: no se usa.
    assertThat(routing.tutor(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT))).isEmpty();
  }

  @Test
  void theStudentTutorUsesTheCourseActivationUntilTheStudentReachesTheirCap() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR, "ENABLED")));
    var tutor = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT);

    when(activations.studentAllocation(COURSE, STUDENT)).thenReturn(Optional.empty());
    assertThat(routing.tutor(tutor)).isPresent();

    when(activations.studentAllocation(COURSE, STUDENT)).thenReturn(Optional.of(new BigDecimal("1.00")));
    when(activations.personalTutorSpend(COURSE, STUDENT)).thenReturn(new BigDecimal("0.40"));
    assertThat(routing.tutor(tutor)).isPresent();

    when(activations.personalTutorSpend(COURSE, STUDENT)).thenReturn(new BigDecimal("1.00"));
    assertThat(routing.tutor(tutor)).isEmpty();
  }

  @Test
  void agentMaterialChatAndModerationNeverUseTheTutorKey() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR, "ENABLED")));

    for (AiCallDomain system : new AiCallDomain[] {AiCallDomain.AGENT, AiCallDomain.RAG, AiCallDomain.MODERATION}) {
      assertThat(routing.tutor(new AiCallAttribution(system, COURSE, STUDENT))).as(system.name()).isEmpty();
    }
    assertThat(routing.tutor(new AiCallAttribution(AiCallDomain.TUTOR, null, STUDENT))).isEmpty();
    assertThat(routing.tutor(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, null))).isPresent();
    verify(activations, never()).personalTutorSpend(COURSE, null);
  }

  @Test
  void theGatewayAdmitsAPersonalKeyOnlyForTheCallItWasActivatedFor() {
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER)).thenReturn(Optional.of(activation(PersonalKeyUse.GENERATOR, "ENABLED")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR, "ENABLED")));

    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, TEACHER), ModelFunction.GENERATOR, CREDENTIAL, TEACHER))
        .isTrue();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT), ModelFunction.TUTOR, CREDENTIAL, TEACHER))
        .isTrue();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT), ModelFunction.TUTOR, UUID.randomUUID(), TEACHER))
        .isFalse();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT), ModelFunction.TUTOR, CREDENTIAL,
        UUID.randomUUID())).isFalse();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.EVALUATOR, COURSE, STUDENT), ModelFunction.EVALUATOR, CREDENTIAL, TEACHER))
        .isFalse();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.TUTOR, null, STUDENT), ModelFunction.TUTOR, CREDENTIAL, TEACHER))
        .isFalse();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT), ModelFunction.TUTOR, null, TEACHER)).isFalse();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT), ModelFunction.TUTOR, CREDENTIAL, null)).isFalse();
  }

  private static Activation activation(PersonalKeyUse use, String deploymentState) {
    return new Activation(TEACHER, COURSE, use, model(deploymentState), Instant.now());
  }

  private static Model model(String deploymentState) {
    return new Model(new ModelDeploymentSummary(UUID.randomUUID(), "fake", "teacher-model", "1", deploymentState),
        false, CREDENTIAL, "Mi Groq", "ACTIVE", TEACHER);
  }
}
