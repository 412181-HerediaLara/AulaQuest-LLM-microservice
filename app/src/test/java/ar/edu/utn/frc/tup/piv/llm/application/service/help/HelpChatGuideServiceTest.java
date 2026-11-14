package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatMessageRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelpChatGuideServiceTest {

  private static final String FEATURE = HelpChatGuideBuilderTest.FEATURE;

  private static HelpMarkdownManualReader.Result canonical;

  private final UUID organizationId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final HelpChatCaller caller = new HelpChatCaller(organizationId, userId, HelpAudience.STUDENT);

  private HelpChatSessionRepositoryPort sessionRepository;
  private HelpManualChunkRepositoryPort chunkRepository;
  private HelpStepImagePort images;
  private List<HelpManualChunk> blocks;
  private HelpChatService service;

  @BeforeAll
  static void readCanonical() {
    canonical = new HelpMarkdownManualReader().read(HelpMarkdownFixture.canonicalPackage(), HelpAudience.STUDENT);
  }

  @BeforeEach
  void setUp() {
    sessionRepository = mock(HelpChatSessionRepositoryPort.class);
    chunkRepository = mock(HelpManualChunkRepositoryPort.class);
    images = mock(HelpStepImagePort.class);
    FixedModelEmbeddingService embeddings = mock(FixedModelEmbeddingService.class);
    when(embeddings.embedQuery(any(), any(Duration.class)))
        .thenReturn(new EmbeddingResult(new float[] {0.1f, 0.2f}, "fake", "fake-model"));
    HelpFeatureRoutePort routes = mock(HelpFeatureRoutePort.class);
    when(routes.findByTitleKey(any(), any())).thenReturn(Optional.of("/profile"));
    blocks = HelpChatGuideBuilderTest.chunksOf(canonical, FEATURE);
    when(chunkRepository.findFeatureBlocks(HelpAudience.STUDENT, organizationId, FEATURE)).thenReturn(blocks);
    when(images.findByFeature(HelpChatGuideBuilderTest.MANUAL_ID, FEATURE))
        .thenReturn(HelpChatGuideBuilderTest.detailsOf(canonical, FEATURE));
    service = new HelpChatService(
        new HelpChatSessions(sessionRepository, mock(HelpChatMessageRepositoryPort.class), 30), chunkRepository,
        new HelpQuestionEmbedder(embeddings, 8000L), new HelpPendingResolver(chunkRepository),
        new HelpChatSettings(600, 0.35, 10), new HelpChatGuideBuilder(images, routes));
  }

  private UUID sessionOn(String lastFeature) {
    Instant now = Instant.now();
    HelpChatSession session = new HelpChatSession(UUID.randomUUID(), organizationId, userId, HelpAudience.STUDENT,
        now, now, now.plusSeconds(1800), lastFeature, null, null);
    when(sessionRepository.findByIdAndOrganizationAndUser(session.id(), organizationId, userId))
        .thenReturn(Optional.of(session));
    return session.id();
  }

  @Test
  void aWholeStepByStepAnswerCarriesTheGuideAndAllSevenSteps() {
    HelpChatResult result = service.chat(null, "¿Cómo hago la 15.20?", caller);

    assertThat(result.guide()).isNotNull();
    assertThat(result.guide().stepCount()).isEqualTo(7);
    assertThat(result.guide().steps()).hasSize(9);
    assertThat(result.guide().route()).isEqualTo("/profile");
    for (int step = 1; step <= 7; step++) {
      assertThat(result.reply()).contains(step + ". ");
    }
    assertThat(result.reply()).doesNotContainIgnoringCase("seguir");
  }

  @Test
  void aQuestionWithoutAKeywordAlsoCarriesTheGuide() {
    HelpChatResult result = service.chat(null, "Mostrame la 15.20", caller);

    assertThat(result.guide()).isNotNull();
    assertThat(result.guide().featureNumber()).isEqualTo(FEATURE);
  }

  @Test
  void anotherBlockCarriesNoGuide() {
    HelpChatResult result = service.chat(null, "¿Qué errores hay en la 15.20?", caller);

    assertThat(result.guide()).isNull();
    assertThat(result.reply()).contains("código tiene que tener 6 caracteres");
  }

  @Test
  void aFeatureWithoutImagesCarriesNoGuide() {
    when(images.findByFeature(HelpChatGuideBuilderTest.MANUAL_ID, FEATURE)).thenReturn(List.of());

    HelpChatResult result = service.chat(null, "¿Cómo hago la 15.20?", caller);

    assertThat(result.guide()).isNull();
    assertThat(result.reply()).contains("En «Estilo de experiencia»");
  }

  @Test
  void anIndexAndAContinuationCarryNoGuide() {
    when(chunkRepository.listFeatures(HelpAudience.STUDENT, organizationId, null))
        .thenReturn(List.of(new HelpFeatureRef(15, "Tu cuenta", FEATURE, HelpChatGuideBuilderTest.TITLE)));

    assertThat(service.chat(null, "¿Qué puedo hacer?", caller).guide()).isNull();
    assertThat(service.chat(sessionOn(FEATURE), "seguir", caller).guide()).isNull();
  }

  @Test
  void aServiceBuiltWithTheLegacyConstructorNeverCarriesAGuide() {
    HelpChatService legacy = new HelpChatService(
        new HelpChatSessions(sessionRepository, mock(HelpChatMessageRepositoryPort.class), 30), chunkRepository,
        new HelpQuestionEmbedder(mock(FixedModelEmbeddingService.class), 8000L),
        new HelpPendingResolver(chunkRepository), new HelpChatSettings(600, 0.35, 10));

    assertThat(legacy.chat(null, "¿Cómo hago la 15.20?", caller).guide()).isNull();
  }

  @Test
  void everySuggestionSentAsTheNextTurnAnswersThatBlockOfTheSameFeature() {
    HelpChatGuide guide = service.chat(null, "¿Cómo hago la 15.20?", caller).guide();
    assertThat(guide.suggestions()).hasSize(3);

    HelpChatGuide.Suggestion what = guide.suggestions().get(0);
    HelpChatGuide.Suggestion expect = guide.suggestions().get(1);
    HelpChatGuide.Suggestion errors = guide.suggestions().get(2);

    HelpChatResult logic = service.chat(sessionOn(FEATURE), what.message(), caller);
    assertThat(logic.reply()).contains(HelpChatGuideBuilderTest.TITLE).contains("Podés adaptar cómo se ve");
    assertThat(logic.guide()).isNull();

    HelpChatResult result = service.chat(sessionOn(FEATURE), expect.message(), caller);
    assertThat(result.reply()).contains(HelpChatGuideBuilderTest.TITLE).contains("El cambio se ve al instante");
    assertThat(result.guide()).isNull();

    HelpChatResult failures = service.chat(sessionOn(FEATURE), errors.message(), caller);
    assertThat(failures.reply()).contains(HelpChatGuideBuilderTest.TITLE).contains("6 caracteres hexadecimales");
    assertThat(failures.guide()).isNull();
  }
}
