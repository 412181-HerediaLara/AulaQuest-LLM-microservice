package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.CandidateKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PersonalKeyActivationServiceTest {
  private static final PersonalKeyActivationService.Options ACCEPT =
      PersonalKeyActivationService.Options.accepting("v2");
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final String RECOMMENDED = "openai/gpt-oss-120b";
  private static final Instant NOW = Instant.parse("2026-10-21T12:00:00Z");

  private final PersonalKeyActivationPort activations = mock(PersonalKeyActivationPort.class);
  private final CourseModelAssignmentPort models = mock(CourseModelAssignmentPort.class);
  private final ProviderAvailabilityPort providers = mock(ProviderAvailabilityPort.class);
  private final PersonalKeyActivationService service =
      new PersonalKeyActivationService(activations, models, providers, sameOrganization(), new PersonalKeyTerms(""), Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  void installedProvider() {
    when(providers.isInstalled("fake")).thenReturn(true);
  }

  @Test
  void theOwnerSeesTheirModelAndLastFailureAndOthersOnlyWhoseTutorItIs() {
    givenActivations(activation(PersonalKeyUse.GENERATOR), activation(PersonalKeyUse.TUTOR));
    Instant failed = NOW.minusSeconds(60);
    when(activations.lastFailures(eq(COURSE), any(), any())).thenReturn(Map.of(CREDENTIAL, failed));

    var mine = service.view(COURSE, TEACHER);
    var theirs = service.view(COURSE, OTHER);

    assertThat(mine).extracting(PersonalKeyActivationService.Entry::use)
        .containsExactly(PersonalKeyUse.GENERATOR, PersonalKeyUse.TUTOR);
    assertThat(mine).allSatisfy(entry -> {
      assertThat(entry.mine()).isTrue();
      assertThat(entry.status()).isEqualTo("ACTIVE");
      assertThat(entry.model().credentialName()).isEqualTo("Mi Groq");
      assertThat(entry.lastFailureAt()).isEqualTo(failed);
    });
    assertThat(theirs).singleElement().satisfies(entry -> {
      assertThat(entry.use()).isEqualTo(PersonalKeyUse.TUTOR);
      assertThat(entry.owner()).isEqualTo(TEACHER);
      assertThat(entry.mine()).isFalse();
      assertThat(entry.model()).isNull();
      assertThat(entry.lastFailureAt()).isNull();
    });
    assertThat(service.view(COURSE, null)).singleElement()
        .satisfies(entry -> assertThat(entry.use()).isEqualTo(PersonalKeyUse.TUTOR));
  }

  @Test
  void aKeyTheGatewayCutShowsAsSuspendedWithTheReasonAndDateOnlyToItsOwner() {
    var availability = mock(CredentialEconomicAvailability.class);
    var until = NOW.plusSeconds(600);
    when(availability.suspensionOf(CREDENTIAL)).thenReturn(Optional.of(
        new CredentialEconomicAvailabilityPort.Suspension(UUID.randomUUID(), "REPEATED_FAILURES", NOW, until)));
    service.setAvailability(availability);
    givenActivations(activation(PersonalKeyUse.TUTOR));

    var mine = service.view(COURSE, TEACHER).get(0);
    var theirs = service.view(COURSE, OTHER).get(0);

    assertThat(mine.status()).isEqualTo("SUSPENDED");
    assertThat(mine.suspension().reason()).isEqualTo("REPEATED_FAILURES");
    assertThat(mine.suspension().until()).isEqualTo(until);
    assertThat(theirs.status()).isEqualTo("SUSPENDED");
    assertThat(theirs.suspension()).isNull();
  }

  @Test
  void onlyTheOwnerCanProbeAndTheTargetIsTheirKeyAndModel() {
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR)));

    var target = service.probeTarget(COURSE, PersonalKeyUse.TUTOR, TEACHER);

    assertThat(target.credentialId()).isEqualTo(CREDENTIAL);
    assertThat(target.modelId()).isEqualTo("m");
    assertThatThrownBy(() -> service.probeTarget(COURSE, PersonalKeyUse.TUTOR, OTHER))
        .isInstanceOf(CodedException.class).hasMessageContaining("key tuya");
    assertThatThrownBy(() -> service.probeTarget(COURSE, PersonalKeyUse.AGENT, TEACHER))
        .isInstanceOf(CodedException.class);
    assertThat(service.entryOf(COURSE, PersonalKeyUse.TUTOR, TEACHER).orElseThrow().status()).isEqualTo("ACTIVE");
    assertThat(service.entryOf(COURSE, PersonalKeyUse.AGENT, TEACHER)).isEmpty();
  }

  @Test
  void theViewListsEveryUseTheCourseHasInTheOrderOfTheUses() {
    givenActivations(java.util.Arrays.stream(PersonalKeyUse.values()).map(PersonalKeyActivationServiceTest::activation)
        .toArray(Activation[]::new));

    assertThat(service.view(COURSE, TEACHER)).extracting(PersonalKeyActivationService.Entry::use)
        .containsExactly(PersonalKeyUse.values());
    assertThat(service.view(COURSE, OTHER)).extracting(PersonalKeyActivationService.Entry::use)
        .containsExactly(PersonalKeyUse.TUTOR, PersonalKeyUse.CODE_AGENT, PersonalKeyUse.MODERATOR, PersonalKeyUse.AUTHORING,
            PersonalKeyUse.PRACTICAL_GRADER, PersonalKeyUse.OPEN_ANSWER_GRADER, PersonalKeyUse.AGENT,
            PersonalKeyUse.EVALUATOR, PersonalKeyUse.EMBEDDING);
  }

  @Test
  void activatesAModelOfOneOfTheTeachersOwnKeys() {
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR)));
    when(activations.find(COURSE, PersonalKeyUse.GENERATOR, TEACHER)).thenReturn(Optional.of(activation(PersonalKeyUse.GENERATOR)));

    var tutor = service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, ACCEPT);
    var generator = service.activate(COURSE, PersonalKeyUse.GENERATOR, DEPLOYMENT, TEACHER, ACCEPT);

    assertThat(tutor.use()).isEqualTo(PersonalKeyUse.TUTOR);
    assertThat(generator.use()).isEqualTo(PersonalKeyUse.GENERATOR);
    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.TUTOR), eq(DEPLOYMENT), any());
    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.GENERATOR), eq(DEPLOYMENT), any());
  }

  @Test
  void anActivationWakesWhatThePolicyWasHoldingInTheCourse() {
    var wakeup = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup.class);
    service.setHoldWakeup(wakeup);
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(activation(PersonalKeyUse.TUTOR)));

    service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, ACCEPT);

    verify(wakeup).wake(COURSE);
  }

  @Test
  void rejectsSomeoneElsesKeyAPlatformKeyAndUnusableOrNonChatModels() {
    assertRejected(List.of(), "no existe");
    assertRejected(List.of(candidate(OTHER, true, "chat")), "tus keys personales");
    assertRejected(List.of(candidate(null, true, "chat")), "tus keys personales");
    assertRejected(List.of(candidate(TEACHER, false, "chat")), "no está habilitado");
    assertRejected(List.of(candidate(TEACHER, true, "embedding")), "modelo de chat");
    assertRejected(List.of(candidate(TEACHER, true, "moderation")), "modelo de chat");
    when(providers.isInstalled("fake")).thenReturn(false);
    assertRejected(List.of(candidate(TEACHER, true, "chat")), "no está habilitado");
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void onlyARecommendedModelCanBeActivatedWhereTheFunctionHasOne() {
    var other = candidate(TEACHER, true, "chat", "meta-llama/llama-3.3-70b-instruct");
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(other));

    for (PersonalKeyUse use : new PersonalKeyUse[] {PersonalKeyUse.TUTOR, PersonalKeyUse.GENERATOR,
        PersonalKeyUse.MODERATOR}) {
      assertThatThrownBy(() -> service.activate(COURSE, use, DEPLOYMENT, TEACHER, ACCEPT))
          .isInstanceOfSatisfying(CodedException.class, error -> {
            assertThat(error.code()).isEqualTo("LLM_DEPLOYMENT_KIND_MISMATCH");
            assertThat(error.params()).containsEntry("function", use.name()).containsKey("recommended");
          });
    }
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void anyChatModelCanBeActivatedWhereTheFunctionHasNoRecommendedOne() {
    when(models.candidates(List.of(DEPLOYMENT)))
        .thenReturn(List.of(candidate(TEACHER, true, "chat", "meta-llama/llama-3.3-70b-instruct")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.AGENT), any())).thenReturn(Optional.of(activation(PersonalKeyUse.AGENT)));

    assertThat(service.activate(COURSE, PersonalKeyUse.AGENT, DEPLOYMENT, TEACHER, ACCEPT).use())
        .isEqualTo(PersonalKeyUse.AGENT);
    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.AGENT), eq(DEPLOYMENT), any());
  }

  @Test
  void theEvaluatorOnlyAdmitsTheSameModelThatTheAdministrationCalibrated() {
    var equivalence = mock(EvaluatorModelEquivalence.class);
    service.setEquivalence(equivalence);
    when(models.candidates(List.of(DEPLOYMENT)))
        .thenReturn(List.of(candidate(TEACHER, true, "chat", "qwen/qwen3.8-27b")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.EVALUATOR), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.EVALUATOR)));
    when(equivalence.activeModelId(COURSE)).thenReturn(Optional.of("qwen/qwen3.8-27b"));

    when(equivalence.sameAsActive(COURSE, DEPLOYMENT)).thenReturn(false);
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.EVALUATOR, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("LLM_DEPLOYMENT_KIND_MISMATCH");
          assertThat(error.params()).containsEntry("recommended", List.of("qwen/qwen3.8-27b"));
        }).hasMessageContaining("mismo modelo");
    verify(activations, never()).put(any(), any(), any(), any(), any());

    when(equivalence.sameAsActive(COURSE, DEPLOYMENT)).thenReturn(true);
    assertThat(service.activate(COURSE, PersonalKeyUse.EVALUATOR, DEPLOYMENT, TEACHER, ACCEPT).use())
        .isEqualTo(PersonalKeyUse.EVALUATOR);
    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.EVALUATOR), eq(DEPLOYMENT), any());
  }

  @Test
  void withoutTheEquivalenceRuleNoEvaluatorKeyIsEverActivated() {
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat")));

    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.EVALUATOR, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOf(CodedException.class);
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void anActivationThatWasNotSavedIsAConflict() {
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void deactivatesThroughThePort() {
    when(activations.find(COURSE, PersonalKeyUse.TUTOR, OTHER))
        .thenReturn(Optional.of(new Activation(OTHER, COURSE, PersonalKeyUse.TUTOR, activation(PersonalKeyUse.TUTOR).model(), NOW)));
    when(activations.delete(COURSE, PersonalKeyUse.TUTOR, OTHER)).thenReturn(true);

    assertThat(service.deactivate(COURSE, PersonalKeyUse.TUTOR, OTHER, () -> false)).isTrue();
    assertThat(service.deactivate(COURSE, PersonalKeyUse.GENERATOR, TEACHER, () -> false)).isFalse();
  }

  @Test
  void aKeyThatStoppedBeingUsableShowsAsUnavailable() {
    var disabled = new Activation(TEACHER, COURSE, PersonalKeyUse.TUTOR,
        new Model(new ModelDeploymentSummary(DEPLOYMENT, "fake", "m", "1", "ENABLED"), true, CREDENTIAL, "Mi Groq",
            "ACTIVE", TEACHER), NOW);
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.TUTOR), any())).thenReturn(Optional.of(disabled));
    givenActivations(disabled);

    assertThat(service.view(COURSE, OTHER)).singleElement()
        .satisfies(entry -> assertThat(entry.status()).isEqualTo("UNAVAILABLE"));
  }

  @Test
  void anEmbeddingModelIsAdmittedOnlyForTheEmbeddingUseAndWith768Dimensions() {
    var embeddings = mock(EmbeddingInvocationService.class);
    service.setEmbeddings(embeddings);
    when(models.candidates(List.of(DEPLOYMENT)))
        .thenReturn(List.of(candidate(TEACHER, true, "embedding", "nomic-embed-text")));
    when(embeddings.probeDimensions(any(), any())).thenReturn(768);
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.EMBEDDING), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.EMBEDDING)));

    assertThat(service.activate(COURSE, PersonalKeyUse.EMBEDDING, DEPLOYMENT, TEACHER, ACCEPT).use())
        .isEqualTo(PersonalKeyUse.EMBEDDING);
    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.EMBEDDING), eq(DEPLOYMENT), any());
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.TUTOR, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOf(CodedException.class).hasMessageContaining("modelo de chat");
  }

  @Test
  void anEmbeddingModelOfAnotherDimensionOrOneThatCannotBeProbedIsRejected() {
    var embeddings = mock(EmbeddingInvocationService.class);
    service.setEmbeddings(embeddings);
    when(models.candidates(List.of(DEPLOYMENT)))
        .thenReturn(List.of(candidate(TEACHER, true, "embedding", "text-embedding-3-large")));
    when(embeddings.probeDimensions(any(), any())).thenReturn(3072);

    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.EMBEDDING, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("LLM_DEPLOYMENT_KIND_MISMATCH");
          assertThat(error.params()).containsEntry("expectedDimensions", 768).containsEntry("actualDimensions", 3072);
        });
    when(embeddings.probeDimensions(any(), any())).thenThrow(new IllegalStateException("sin saldo"));
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.EMBEDDING, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("LLM_DEPLOYMENT_DISABLED"));
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void aChatModelIsRejectedForTheEmbeddingUseAndNoProbeMeansNoActivation() {
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat")));
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.EMBEDDING, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOf(CodedException.class).hasMessageContaining("modelo de embeddings");
    when(models.candidates(List.of(DEPLOYMENT)))
        .thenReturn(List.of(candidate(TEACHER, true, "embedding", "nomic-embed-text")));
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.EMBEDDING, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOf(CodedException.class).hasMessageContaining("dimensiones");
    verify(activations, never()).put(any(), any(), any(), any(), any());
  }

  @Test
  void aModelOutsideTheListCannotBeActivatedForGrading() {
    var organization = sameOrganization();
    var organizationId = UUID.randomUUID();
    when(organization.organizationOfCourse(COURSE)).thenReturn(Optional.of(organizationId));
    var grading = new PracticalGraderAllowedModels() {
      @Override
      public List<PracticalGraderAllowedModels.Model> list(UUID id) {
        return List.of(new PracticalGraderAllowedModels.Model("fake", "listed-model"));
      }

      @Override
      public void replace(UUID id, List<PracticalGraderAllowedModels.Model> models, UUID actor, Instant at) {
        throw new UnsupportedOperationException();
      }
    };
    var restricted = new PersonalKeyActivationService(activations, models, providers, organization,
        new PersonalKeyTerms(""), Clock.fixed(NOW, ZoneOffset.UTC));
    restricted.setGraderModels(grading);
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat", "other-model")));

    assertThatThrownBy(() -> restricted.activate(COURSE, PersonalKeyUse.PRACTICAL_GRADER, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOfSatisfying(CodedException.class, failure -> {
          assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_MODEL_NOT_ALLOWED_FOR_GRADING);
          assertThat(failure.params()).containsEntry("reason", "model_not_allowed_for_grading");
        });
    verify(activations, never()).put(any(), any(), any(), any(), any());

    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(List.of(candidate(TEACHER, true, "chat", "listed-model")));
    when(activations.find(eq(COURSE), eq(PersonalKeyUse.PRACTICAL_GRADER), any()))
        .thenReturn(Optional.of(activation(PersonalKeyUse.PRACTICAL_GRADER)));

    restricted.activate(COURSE, PersonalKeyUse.PRACTICAL_GRADER, DEPLOYMENT, TEACHER, ACCEPT);

    verify(activations).put(eq(TEACHER), eq(COURSE), eq(PersonalKeyUse.PRACTICAL_GRADER), eq(DEPLOYMENT), any());
  }

  private void givenActivations(Activation... activations) {
    when(this.activations.findAll(COURSE)).thenReturn(List.of(activations));
  }

  private void assertRejected(List<Candidate> found, String message) {
    when(models.candidates(List.of(DEPLOYMENT))).thenReturn(found);
    assertThatThrownBy(() -> service.activate(COURSE, PersonalKeyUse.GENERATOR, DEPLOYMENT, TEACHER, ACCEPT))
        .isInstanceOf(CodedException.class).hasMessageContaining(message);
  }

  private static Candidate candidate(UUID owner, boolean usable, String kind) {
    return candidate(owner, usable, kind, RECOMMENDED);
  }

  private static Candidate candidate(UUID owner, boolean usable, String kind, String modelId) {
    return new Candidate(DEPLOYMENT, usable, new CandidateKey(CREDENTIAL, null, owner), kind, "fake", modelId);
  }

  private static Activation activation(PersonalKeyUse use) {
    return new Activation(TEACHER, COURSE, use, new Model(new ModelDeploymentSummary(DEPLOYMENT, "fake", "m", "1",
        "ENABLED"), false, CREDENTIAL, "Mi Groq", "ACTIVE", TEACHER), NOW);
  }

  private static PersonalKeyOrganization sameOrganization() {
    var organization = mock(PersonalKeyOrganization.class);
    when(organization.credentialInCourseOrganization(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
        .thenReturn(true);
    return organization;
  }
}
