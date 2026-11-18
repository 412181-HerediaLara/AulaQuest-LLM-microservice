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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels;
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
  private final PersonalKeyRouting routing = new PersonalKeyRouting(activations, sameOrganization());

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
    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(new BigDecimal("0.40"));
    assertThat(routing.tutor(tutor)).isPresent();

    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(new BigDecimal("1.00"));
    assertThat(routing.tutor(tutor)).isEmpty();
  }

  @Test
  void codeAgentUsesTheCourseTeacherKeyAndRespectsStudentCap() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.CODE_AGENT), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.CODE_AGENT, "ENABLED")));
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, STUDENT);
    when(activations.studentAllocation(COURSE, STUDENT)).thenReturn(Optional.of(new BigDecimal("1.00")));
    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(new BigDecimal("0.40"));
    assertThat(routing.resolve(PersonalKeyUse.CODE_AGENT, attribution)).isPresent();
    assertThat(routing.admits(attribution, ModelFunction.CODE_AGENT, CREDENTIAL, TEACHER)).isTrue();
    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(new BigDecimal("1.00"));
    assertThat(routing.resolve(PersonalKeyUse.CODE_AGENT, attribution)).isEmpty();
  }

  @Test
  void agentMaterialChatAndModerationNeverUseTheTutorKey() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR, "ENABLED")));

    for (AiCallDomain system : new AiCallDomain[] {AiCallDomain.AGENT, AiCallDomain.RAG, AiCallDomain.MODERATION}) {
      assertThat(routing.tutor(new AiCallAttribution(system, COURSE, STUDENT))).as(system.name()).isEmpty();
    }
    assertThat(routing.tutor(new AiCallAttribution(AiCallDomain.TUTOR, null, STUDENT))).isEmpty();
    assertThat(routing.tutor(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, null))).isPresent();
    verify(activations, never()).personalKeySpend(COURSE, null);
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

  @Test
  void eachSharedUseResolvesOnlyForTheCallsOfItsDomainAndFunction() {
    for (PersonalKeyUse use : PersonalKeyUse.values()) {
      when(activations.find(eq(COURSE), eq(use), any())).thenReturn(Optional.of(activation(use, "ENABLED")));
    }
    var classifier = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT);

    assertThat(routing.resolve(PersonalKeyUse.MODERATOR, classifier)).isPresent();
    assertThat(routing.resolve(PersonalKeyUse.MODERATOR, new AiCallAttribution(AiCallDomain.AUTHORING, COURSE, null)))
        .isEmpty();
    for (PersonalKeyUse use : new PersonalKeyUse[] {PersonalKeyUse.AUTHORING, PersonalKeyUse.PRACTICAL_GRADER,
        PersonalKeyUse.OPEN_ANSWER_GRADER, PersonalKeyUse.AGENT}) {
      var call = new AiCallAttribution(use.domain(), COURSE, null);
      assertThat(routing.resolve(use, call)).as(use.name()).hasValueSatisfying(
          candidate -> assertThat(candidate.credentialId()).isEqualTo(CREDENTIAL));
      assertThat(routing.resolve(use, new AiCallAttribution(AiCallDomain.RAG, COURSE, null))).as(use.name()).isEmpty();
      assertThat(routing.resolve(use, new AiCallAttribution(use.domain(), null, null))).as(use.name()).isEmpty();
      assertThat(routing.admits(call, use.function(), CREDENTIAL, TEACHER)).as(use.name()).isTrue();
      assertThat(routing.admits(call, use.function(), CREDENTIAL, UUID.randomUUID())).as(use.name()).isFalse();
      assertThat(routing.admits(call, use.function(), UUID.randomUUID(), TEACHER)).as(use.name()).isFalse();
    }
  }

  @Test
  void theClassifierKeyIsOnlyForTheTutorDomainCallsOfTheModeratorFunction() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.MODERATOR), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.MODERATOR, "ENABLED")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR, "ENABLED")));
    var tutorDomain = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT);

    assertThat(routing.admits(tutorDomain, ModelFunction.MODERATOR, CREDENTIAL, TEACHER)).isTrue();
    assertThat(routing.admits(tutorDomain, ModelFunction.TUTOR, CREDENTIAL, TEACHER)).isTrue();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.MODERATION, COURSE, STUDENT), ModelFunction.MODERATOR,
        CREDENTIAL, TEACHER)).isFalse();
    assertThat(routing.admits(tutorDomain, ModelFunction.MODERATOR, CREDENTIAL, UUID.randomUUID())).isFalse();
  }

  @Test
  void anActivationOfAnotherUseNeverAdmitsTheCall() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR, "ENABLED")));
    var agent = new AiCallAttribution(AiCallDomain.AGENT, COURSE, STUDENT);

    // Un profesor con key solo en el tutor no la ve en el agente (D7).
    assertThat(routing.admits(agent, ModelFunction.AGENT, CREDENTIAL, TEACHER)).isFalse();
    assertThat(routing.admits(agent, ModelFunction.TUTOR, CREDENTIAL, TEACHER)).isFalse();
    assertThat(routing.resolve(PersonalKeyUse.AGENT, agent)).isEmpty();
  }

  @Test
  void theStudentCapAppliesToEverythingStudentsSeeButNotToThePracticalGenerator() {
    when(activations.studentAllocation(COURSE, STUDENT)).thenReturn(Optional.of(new BigDecimal("1.00")));
    when(activations.personalKeySpend(COURSE, STUDENT)).thenReturn(new BigDecimal("1.00"));
    for (PersonalKeyUse use : PersonalKeyUse.values()) {
      when(activations.find(eq(COURSE), eq(use), any())).thenReturn(Optional.of(activation(use, "ENABLED")));
    }

    for (PersonalKeyUse use : new PersonalKeyUse[] {PersonalKeyUse.TUTOR, PersonalKeyUse.MODERATOR,
        PersonalKeyUse.AGENT, PersonalKeyUse.PRACTICAL_GRADER, PersonalKeyUse.OPEN_ANSWER_GRADER}) {
      assertThat(use.visibleToStudents()).as(use.name()).isTrue();
      assertThat(routing.resolve(use, new AiCallAttribution(use.domain(), COURSE, STUDENT))).as(use.name()).isEmpty();
    }
    assertThat(PersonalKeyUse.AUTHORING.visibleToStudents()).isFalse();
    assertThat(PersonalKeyUse.GENERATOR.visibleToStudents()).isFalse();
    assertThat(routing.resolve(PersonalKeyUse.AUTHORING, new AiCallAttribution(AiCallDomain.AUTHORING, COURSE, STUDENT)))
        .isPresent();
  }

  @Test
  void theCapNeedsAStudentSoTheGradersThatCarryNoneAreNotCapped() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.OPEN_ANSWER_GRADER), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.OPEN_ANSWER_GRADER, "ENABLED")));

    assertThat(routing.resolve(PersonalKeyUse.OPEN_ANSWER_GRADER,
        new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, COURSE, null))).isPresent();
    verify(activations, never()).personalKeySpend(any(), any());
  }

  // B16: la calibración corre bajo PLATFORM; una key personal nunca se admite ahí, con ninguna función.
  @Test
  void aPersonalKeyIsNeverAdmittedForPlatformCallsOrCalibration() {
    for (PersonalKeyUse use : PersonalKeyUse.values()) {
      when(activations.find(eq(COURSE), eq(use), any())).thenReturn(Optional.of(activation(use, "ENABLED")));
    }
    for (ModelFunction function : ModelFunction.values()) {
      for (AiCallDomain domain : new AiCallDomain[] {AiCallDomain.PLATFORM, AiCallDomain.UNATTRIBUTED}) {
        assertThat(routing.admits(new AiCallAttribution(domain, COURSE, TEACHER), function, CREDENTIAL, TEACHER))
            .as(domain + "/" + function).isFalse();
      }
    }
    for (PersonalKeyUse use : PersonalKeyUse.values()) {
      assertThat(routing.resolve(use, new AiCallAttribution(AiCallDomain.PLATFORM, COURSE, TEACHER)))
          .as(use.name()).isEmpty();
    }
  }

  @Test
  void aSuspendedKeyIsNotTriedAndTheCallGoesToTheSystem() {
    var availability = mock(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability.class);
    routing.setAvailability(availability);
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.AGENT), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.AGENT, "ENABLED")));
    var call = new AiCallAttribution(AiCallDomain.AGENT, COURSE, STUDENT);

    when(availability.permitsPersonal(CREDENTIAL)).thenReturn(true);
    assertThat(routing.resolve(PersonalKeyUse.AGENT, call)).isPresent();
    when(availability.permitsPersonal(CREDENTIAL)).thenReturn(false);
    assertThat(routing.resolve(PersonalKeyUse.AGENT, call)).isEmpty();
    // El guardarraíl no mira la suspensión: "Probar" despacha con la key suspendida para reabrirla.
    assertThat(routing.admits(call, ModelFunction.AGENT, CREDENTIAL, TEACHER)).isTrue();
  }

  @Test
  void theEvaluatorKeyIsUsedOnlyWhileItIsStillTheCalibratedModelOfTheCourse() {
    var equivalence = mock(EvaluatorModelEquivalence.class);
    routing.setEquivalence(equivalence);
    var deployment = UUID.randomUUID();
    var activation = new Activation(TEACHER, COURSE, PersonalKeyUse.EVALUATOR, new Model(
        new ModelDeploymentSummary(deployment, "fake", "m", "1", "ENABLED"), false, CREDENTIAL, "k", "ACTIVE", TEACHER),
        Instant.now());
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.EVALUATOR), any())).thenReturn(Optional.of(activation));
    var attempt = new AiCallAttribution(AiCallDomain.EVALUATOR, COURSE, STUDENT);
    var openAnswers = new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, COURSE, null);

    when(equivalence.sameAsActive(COURSE, deployment)).thenReturn(true);
    assertThat(routing.resolve(PersonalKeyUse.EVALUATOR, attempt)).isPresent();
    assertThat(routing.resolve(PersonalKeyUse.EVALUATOR, openAnswers)).isPresent();
    assertThat(routing.admits(attempt, ModelFunction.EVALUATOR, CREDENTIAL, TEACHER)).isTrue();
    assertThat(routing.admits(openAnswers, ModelFunction.EVALUATOR, CREDENTIAL, TEACHER)).isTrue();
    assertThat(routing.admits(openAnswers, ModelFunction.OPEN_ANSWER_GRADER, CREDENTIAL, TEACHER)).isFalse();

    // La administración recalibró con otro modelo: la key del docente deja de usarse.
    when(equivalence.sameAsActive(COURSE, deployment)).thenReturn(false);
    assertThat(routing.resolve(PersonalKeyUse.EVALUATOR, attempt)).isEmpty();
    // Y el guardarraíl del despacho lo vuelve a rechazar (D2).
    assertThat(routing.admits(attempt, ModelFunction.EVALUATOR, CREDENTIAL, TEACHER)).isFalse();
  }

  @Test
  void anEvaluatorKeyWithoutTheEquivalenceRuleIsNeverResolved() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.EVALUATOR), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.EVALUATOR, "ENABLED")));

    assertThat(routing.resolve(PersonalKeyUse.EVALUATOR, new AiCallAttribution(AiCallDomain.EVALUATOR, COURSE, STUDENT)))
        .isEmpty();
  }

  @Test
  void aGeneratorCallNeedsTheRequestingTeacher() {
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER))
        .thenReturn(Optional.of(activation(PersonalKeyUse.GENERATOR, "ENABLED")));

    assertThat(routing.resolve(PersonalKeyUse.GENERATOR, new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, null)))
        .isEmpty();
    assertThat(routing.admits(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, UUID.randomUUID()),
        ModelFunction.GENERATOR, CREDENTIAL, TEACHER)).isFalse();
  }

  @Test
  void anActivationLeftOutsideTheListIsNotUsableForGrading() {
    var organization = sameOrganization();
    var organizationId = UUID.randomUUID();
    when(organization.organizationOfCourse(COURSE)).thenReturn(Optional.of(organizationId));
    var listed = new java.util.ArrayList<PracticalGraderAllowedModels.Model>();
    var restricted = new PersonalKeyRouting(activations, organization);
    restricted.setGraderModels(new PracticalGraderAllowedModels() {
      @Override
      public java.util.List<PracticalGraderAllowedModels.Model> list(UUID id) {
        return listed;
      }

      @Override
      public void replace(UUID id, java.util.List<PracticalGraderAllowedModels.Model> models, UUID actor,
          Instant at) {
        throw new UnsupportedOperationException();
      }
    });
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.PRACTICAL_GRADER), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.PRACTICAL_GRADER, "ENABLED")));
    var grading = new AiCallAttribution(AiCallDomain.PRACTICAL_GRADER, COURSE, null);

    // No list admits any model.
    assertThat(restricted.inspect(PersonalKeyUse.PRACTICAL_GRADER, grading).state())
        .isEqualTo(PersonalKeyRouting.KeyState.USABLE);

    listed.add(new PracticalGraderAllowedModels.Model("fake", "another-model"));
    var outside = restricted.inspect(PersonalKeyUse.PRACTICAL_GRADER, grading);
    assertThat(outside.state()).isEqualTo(PersonalKeyRouting.KeyState.NOT_ALLOWED);
    assertThat(outside.candidate()).isEmpty();

    listed.add(new PracticalGraderAllowedModels.Model("FAKE", "Teacher-Model"));
    assertThat(restricted.inspect(PersonalKeyUse.PRACTICAL_GRADER, grading).state())
        .isEqualTo(PersonalKeyRouting.KeyState.USABLE);
  }

  private static Activation activation(PersonalKeyUse use, String deploymentState) {
    return new Activation(TEACHER, COURSE, use, model(deploymentState), Instant.now());
  }

  private static Model model(String deploymentState) {
    return new Model(new ModelDeploymentSummary(UUID.randomUUID(), "fake", "teacher-model", "1", deploymentState),
        false, CREDENTIAL, "Mi Groq", "ACTIVE", TEACHER);
  }

  private static PersonalKeyOrganization sameOrganization() {
    var organization = mock(PersonalKeyOrganization.class);
    when(organization.credentialInCourseOrganization(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
        .thenReturn(true);
    return organization;
  }
}
