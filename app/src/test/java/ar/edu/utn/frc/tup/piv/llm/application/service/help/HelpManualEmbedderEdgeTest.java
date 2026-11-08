package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Casos de borde de {@link HelpManualEmbedder}: respuestas incompletas, vectores nulos y textos largos. */
class HelpManualEmbedderEdgeTest {

  private EmbeddingInvocationService embeddingService;
  private HelpManualRepositoryPort manualRepository;
  private HelpManualEmbedder embedder;
  private final UUID manualId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    embeddingService = mock(EmbeddingInvocationService.class);
    manualRepository = mock(HelpManualRepositoryPort.class);
    embedder = new HelpManualEmbedder(embeddingService, manualRepository, 32, 15000L, mock(ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.class),
        "00000000-0000-4000-8000-000000000001");
  }

  private HelpManualChunk chunk(String content) {
    HelpSectionRef section = new HelpSectionRef(1, "Grupo", "1.1", "Funcionalidad", HelpBlockType.PROCEDIMIENTO);
    return new HelpManualChunk(UUID.randomUUID(), manualId, 1, 0, content, section, null);
  }

  @Test
  void aNullProviderAnswerIsRetriedAndThenFails() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenReturn(null);

    assertThatThrownBy(() -> embedder.embed(manualId, UUID.randomUUID(), List.of(chunk("texto"))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("menos embeddings");
    verify(embeddingService, times(2)).embedBatch(anyList(), any(Duration.class));
  }

  @Test
  void aShortProviderAnswerFails() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenReturn(List.of());

    assertThatThrownBy(() -> embedder.embed(manualId, UUID.randomUUID(), List.of(chunk("texto"))))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aProviderExceptionIsRetriedOnceAndThenPropagated() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenThrow(new IllegalArgumentException("caído"));

    assertThatThrownBy(() -> embedder.embed(manualId, UUID.randomUUID(), List.of(chunk("texto"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("caído");
    verify(embeddingService, times(2)).embedBatch(anyList(), any(Duration.class));
  }

  @Test
  void aZeroVectorIsKeptAsIsInsteadOfDividingByZero() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenReturn(List.of(new EmbeddingResult(new float[] {0f, 0f}, "p", "m")));

    List<HelpManualChunk> out = embedder.embed(manualId, UUID.randomUUID(), List.of(chunk("texto")));

    assertThat(out.get(0).embedding()).containsExactly(0f, 0f);
  }

  @Test
  void aLongBlockIsSplitAndTheVectorsAreAveragedAndNormalized() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenAnswer(call ->
        ((List<?>) call.getArgument(0)).stream()
            .map(text -> new EmbeddingResult(new float[] {3f, 4f}, "p", "m")).toList());

    List<HelpManualChunk> out = embedder.embed(manualId, UUID.randomUUID(), List.of(chunk("x".repeat(4000))));

    assertThat(out.get(0).embedding()).hasSize(2);
    assertThat(out.get(0).embedding()[0]).isEqualTo(0.6f, org.assertj.core.data.Offset.offset(1e-5f));
    assertThat(out.get(0).embedding()[1]).isEqualTo(0.8f, org.assertj.core.data.Offset.offset(1e-5f));
    verify(manualRepository, times(1)).touchProgress(any(), any());
  }

  @Test
  void anEmptyBlockStillProducesOneSegment() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenReturn(List.of(new EmbeddingResult(new float[] {1f, 0f}, "p", "m")));

    List<HelpManualChunk> out = embedder.embed(manualId, UUID.randomUUID(), List.of(chunk("")));

    assertThat(out.get(0).embedding()).containsExactly(1f, 0f);
  }

  @Test
  void aMissingVectorLeavesTheBlockWithoutEmbedding() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenReturn(List.of(new EmbeddingResult(null, "p", "m")));

    List<HelpManualChunk> out = embedder.embed(manualId, UUID.randomUUID(), List.of(chunk("texto")));

    assertThat(out.get(0).embedding()).isNull();
  }

  @Test
  void theBatchCallsAreAttributedToThePlatformAndTheUploader() {
    UUID uploader = UUID.randomUUID();
    java.util.concurrent.atomic.AtomicReference<ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution> seen =
        new java.util.concurrent.atomic.AtomicReference<>();
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenAnswer(call -> {
      seen.set(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.current());
      return List.of(new ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult(new float[] {1f}, "p", "m"));
    });

    embedder.embed(manualId, uploader, List.of(chunk("texto")));

    assertThat(seen.get().domain()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.PLATFORM);
    assertThat(seen.get().userId()).isEqualTo(uploader);
  }

  @Test
  void aManualOverTheSegmentCapFailsBeforeCallingTheProvider() {
    List<HelpManualChunk> many = java.util.stream.IntStream.range(0, HelpManualEmbedder.MAX_SEGMENTS + 1)
        .mapToObj(i -> chunk("texto"))
        .toList();

    assertThatThrownBy(() -> embedder.embed(manualId, UUID.randomUUID(), many))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException.class)
        .hasMessageContaining("máximo");
    verify(embeddingService, times(0)).embedBatch(anyList(), any(Duration.class));
  }

  @Test
  void embeddingsRunBoundToTheConfiguredOrganization() {
    var organizations = mock(ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.class);
    var bound = UUID.fromString("00000000-0000-4000-8000-000000000001");
    var configured = new HelpManualEmbedder(embeddingService, manualRepository, 32, 15000L, organizations,
        " " + bound + " ");
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenReturn(List.of(new ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult(new float[] {1f}, "p", "m", 1)));

    configured.embed(manualId, UUID.randomUUID(), List.of(chunk("texto")));

    verify(organizations).bindOrganization(bound);
  }

  @Test
  void withoutAConfiguredOrganizationTheIndexingFailsWithAClearMessage() {
    var unconfigured = new HelpManualEmbedder(embeddingService, manualRepository, 32, 15000L,
        mock(ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.class), "");

    assertThatThrownBy(() -> unconfigured.embed(manualId, UUID.randomUUID(), List.of(chunk("texto"))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("llm.help.manuals.embedding-organization-id");
  }
}
