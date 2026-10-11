package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures.fragment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.QuestionModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.FragmentSelectionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionGenerationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionJsonReader;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ModelUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Productor real: genera la versión 1 del borrador y no la duplica en un reintento. */
class QuestionDraftProducerTest {

  private static final long SEED = 11L;
  private static final Instant NOW = Instant.parse("2026-10-03T12:00:00Z");
  private static final GeneratorLimits LIMITS = GeneratorLimits.defaults();
  private static final GenerationRequestValidator VALIDATOR =
      new GenerationRequestValidator(LIMITS);
  private static final String STATEMENT = "¿Qué hace una función hash con las claves?";

  private final InMemoryGeneratorMaterialAdapter material =
      new InMemoryGeneratorMaterialAdapter();
  private final GenerationDraftStore store = mock(GenerationDraftStore.class);
  private final UUID cohort = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final MaterialDocument doc = new MaterialDocument(UUID.randomUUID(), "a.pdf", 5);

  @BeforeEach
  void loadMaterial() {
    material.addDocument(cohort, doc);
    for (int chunk = 0; chunk < 10; chunk++) {
      material.addFragment(
          fragment(
              doc.id(),
              doc.name(),
              chunk / 2 + 1,
              chunk,
              "El hash mapea claves a posiciones. Fragmento " + chunk));
    }
  }

  private QuestionDraftProducer producer(QuestionModelPort model) {
    var generation =
        new QuestionGenerationService(
            new FragmentSelectionService(material, VALIDATOR),
            model,
            new QuestionJsonReader(new ObjectMapper(), LIMITS),
            VALIDATOR);
    return new QuestionDraftProducer(
        generation, store, VALIDATOR, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private GenerationRequest request(int total) {
    var spec =
        new GenerationSpec(
            GenerationKind.THEORY,
            new PlanRequest(
                total,
                Map.of(QuestionType.MULTIPLE_CHOICE, 100),
                Map.of(Difficulty.MEDIUM, 100)),
            new MaterialScope(List.of(new DocumentRange(doc.id(), null, null)), null),
            null,
            SEED);
    return new GenerationRequest(
        UUID.randomUUID(),
        cohort,
        teacher,
        spec,
        new GenerationRequest.State(
            GenerationStatus.GENERATING, 1, null, NOW, NOW, null),
        new GenerationRequest.Trace("req-1", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"));
  }

  private static String validChoice() {
    return "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + STATEMENT
        + "\",\"options\":[\"a\",\"b\",\"c\",\"d\"],\"correctOptionIndex\":1}";
  }

  @Test
  void produceSavesTheFirstVersionWithOnePendingQuestionPerSlot() {
    var request = request(2);
    when(store.findLatest(cohort, request.id())).thenReturn(Optional.empty());
    var model = new CountingModel(prompt -> validChoice());

    producer(model).produce(request);

    var captor = ArgumentCaptor.forClass(ReviewDraft.class);
    verify(store).saveInitialDraftIfAbsent(captor.capture());
    ReviewDraft draft = captor.getValue();
    assertThat(draft.version()).isEqualTo(1);
    assertThat(draft.status()).isEqualTo(DraftStatus.IN_REVIEW);
    assertThat(draft.generationRequestId()).isEqualTo(request.id());
    assertThat(draft.courseCohortId()).isEqualTo(cohort);
    assertThat(draft.createdBy()).isEqualTo(teacher);
    assertThat(draft.usage().calls()).isEqualTo(2);
    assertThat(draft.createdAt()).isEqualTo(NOW);
    assertThat(draft.questions()).hasSize(2);
    assertThat(draft.questions())
        .allSatisfy(
            question -> {
              assertThat(question.reviewStatus()).isEqualTo(ReviewStatus.PENDING);
              assertThat(question.statement()).isNotBlank();
              assertThat(question.position()).isBetween(1, 2);
              assertThat(question.regenerationsUsed()).isZero();
              assertThat(question.source().documentId()).isEqualTo(doc.id());
            });
  }

  @Test
  void aRequestThatAlreadyHasADraftIsNotGeneratedAgain() {
    var request = request(2);
    when(store.findLatest(cohort, request.id()))
        .thenReturn(
            Optional.of(
                ReviewDraft.initial(
                    UUID.randomUUID(),
                    request.id(),
                    cohort,
                    teacher,
                    ModelUsage.none("v1"),
                    List.of(),
                    NOW)));
    var model = new CountingModel(prompt -> validChoice());

    producer(model).produce(request);

    assertThat(model.calls).isZero();
    verify(store, never()).saveInitialDraftIfAbsent(any());
  }

  @Test
  void everyGenerationCallIsAttributedToTheCourseAndTheTeacherThatAsked() {
    var request = request(2);
    when(store.findLatest(cohort, request.id())).thenReturn(Optional.empty());
    var seen = new java.util.ArrayList<AiCallAttribution>();
    var model =
        new CountingModel(
            prompt -> {
              seen.add(AiCallScope.current());
              return validChoice();
            });

    producer(model).produce(request);

    assertThat(seen).hasSize(2);
    assertThat(seen)
        .allSatisfy(
            attribution -> {
              assertThat(attribution.domain()).isEqualTo(AiCallDomain.GENERATOR);
              assertThat(attribution.courseCohortId()).isEqualTo(cohort);
              assertThat(attribution.userId()).isEqualTo(teacher);
            });
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void failedQuestionsAreStoredWithTheirReasonsAndWithoutContent() {
    var request = request(1);
    when(store.findLatest(cohort, request.id())).thenReturn(Optional.empty());
    var model = new CountingModel(prompt -> "{\"type\":\"MULTIPLE_CHOICE\"}");

    producer(model).produce(request);

    var captor = ArgumentCaptor.forClass(ReviewDraft.class);
    verify(store).saveInitialDraftIfAbsent(captor.capture());
    assertThat(captor.getValue().questions()).hasSize(1);
    assertThat(captor.getValue().questions().get(0).statement()).isNull();
    assertThat(captor.getValue().questions().get(0).failureReasons()).isNotEmpty();
  }

  /** Modelo simulado que cuenta las llamadas y responde con la función dada. */
  private static final class CountingModel implements QuestionModelPort {
    private final Function<String, String> responder;
    private int calls;

    CountingModel(Function<String, String> responderParam) {
      this.responder = responderParam;
    }

    @Override
    public ModelInvocationResult ask(String systemPrompt, String userPrompt) {
      calls++;
      return new ModelInvocationResult(responder.apply(userPrompt), "fake", "fake-gen-v1", 10, 5);
    }
  }
}
