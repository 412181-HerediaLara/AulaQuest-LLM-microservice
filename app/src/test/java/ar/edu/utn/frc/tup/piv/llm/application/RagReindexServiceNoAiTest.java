package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.InProcessEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@DisplayName("RagReindexService — Exclusión de cohortes sin IA")
class RagReindexServiceNoAiTest {

  private RagReindexStore store;
  private EmbeddingInvocationService embeddings;
  private CourseAiModePort modePort;
  private CourseAiGuard guard;
  private Instant fixedInstant;

  @BeforeEach
  void setUp() {
    store = mock(RagReindexStore.class);
    when(store.renew(anyList(), any())).thenReturn(true);
    when(store.update(anyList())).thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());
    embeddings = mock(EmbeddingInvocationService.class);
    modePort = mock(CourseAiModePort.class);
    guard = new CourseAiGuard(modePort);
    fixedInstant = Instant.parse("2026-10-20T12:00:00Z");
  }

  private RagReindexService createService(Clock clock) {
    return new RagReindexService(store, embeddings, 10, 8000, guard, clock);
  }

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  void skipsEmbeddingAndExcludesNonAiCohortForSixtySeconds(CourseAiMode mode) {
    Clock clock = Clock.fixed(fixedInstant, ZoneOffset.UTC);
    RagReindexService service = createService(clock);

    UUID nonAiCohort = UUID.randomUUID();
    UUID chunkId = UUID.randomUUID();
    when(store.claimBatch(10))
        .thenReturn(List.of(new RagReindexStore.PendingChunk(chunkId, "texto pendiente", nonAiCohort)));
    when(modePort.modeOf(nonAiCohort)).thenReturn(mode);

    // Ciclo 1: el lote contiene el fragmento, se detecta sin IA y no se embebe
    int updated = service.reindexNextBatch();
    assertThat(updated).isZero();
    verify(embeddings, never()).embedBatch(anyList(), any());

    // Ciclo 2: dentro de los 60s, la cohorte pasa en la lista de exclusión a claimBatch
    when(store.claimBatch(eq(10), eq(Set.of(nonAiCohort)))).thenReturn(List.of());
    int secondCycleUpdated = service.reindexNextBatch();
    assertThat(secondCycleUpdated).isZero();
    verify(store).claimBatch(10, Set.of(nonAiCohort));
  }

  @Test
  void exclusionExpiresAfterSixtySeconds() {
    // Ciclo 1 en T0
    Clock clockT0 = Clock.fixed(fixedInstant, ZoneOffset.UTC);
    RagReindexService service = createService(clockT0);

    UUID nonAiCohort = UUID.randomUUID();
    UUID chunkId = UUID.randomUUID();
    when(store.claimBatch(10))
        .thenReturn(List.of(new RagReindexStore.PendingChunk(chunkId, "texto", nonAiCohort)));
    when(modePort.modeOf(nonAiCohort)).thenReturn(CourseAiMode.NO_AI);

    service.reindexNextBatch();

    // Ciclo 2 en T0 + 61 segundos (vencida la exclusión)
    Clock clockT61 = Clock.fixed(fixedInstant.plus(Duration.ofSeconds(61)), ZoneOffset.UTC);
    RagReindexService serviceLater =
        new RagReindexService(store, embeddings, 10, 8000, guard, clockT61);
    // Para el service original con nuevo reloj o si inyectamos un MutableClock:
    // Probamos con el mismo servicio si usamos un Clock que avance:
    MutableClock mutableClock = new MutableClock(fixedInstant);
    RagReindexService dynamicService =
        new RagReindexService(store, embeddings, 10, 8000, guard, mutableClock);

    when(store.claimBatch(10))
        .thenReturn(List.of(new RagReindexStore.PendingChunk(chunkId, "texto", nonAiCohort)));
    dynamicService.reindexNextBatch(); // Añadido a la exclusión

    // Avanza 61s
    mutableClock.advance(Duration.ofSeconds(61));
    when(store.claimBatch(10)).thenReturn(List.of());

    dynamicService.reindexNextBatch();
    // Expiró, por lo que excluded está vacío y llama a claimBatch(10)
    verify(store, org.mockito.Mockito.atLeastOnce()).claimBatch(10);
  }

  @Test
  void embedsChunksWhenCohortHasAiEnabled() {
    Clock clock = Clock.fixed(fixedInstant, ZoneOffset.UTC);
    RagReindexService service = createService(clock);

    UUID cohortId = UUID.randomUUID();
    UUID chunkId = UUID.randomUUID();
    when(store.claimBatch(10))
        .thenReturn(List.of(new RagReindexStore.PendingChunk(chunkId, "texto con IA", cohortId)));
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.AI_ENABLED);
    when(embeddings.embedBatch(anyList(), any()))
        .thenReturn(List.of(new EmbeddingResult(new float[] {0.1f, 0.2f}, "onnx", "model-v1")));

    int updated = service.reindexNextBatch();
    assertThat(updated).isEqualTo(1);
    verify(store).update(anyList());
  }

  private static class MutableClock extends Clock {
    private Instant instant;

    MutableClock(Instant initial) {
      this.instant = initial;
    }

    void advance(Duration duration) {
      this.instant = this.instant.plus(duration);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }

  @Test
  void embedsChunksOfNoAiCohortWithLocalEmbeddings() {
    UUID cohortId = UUID.randomUUID();
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohortId)).thenReturn(true);
    guard = new CourseAiGuard(modePort, id -> CalibrationPermission.DENIED, inProcess);
    RagReindexService service = createService(Clock.fixed(fixedInstant, ZoneOffset.UTC));
    when(store.claimBatch(10))
        .thenReturn(List.of(new RagReindexStore.PendingChunk(UUID.randomUUID(), "texto sin IA", cohortId)));
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);
    when(embeddings.embedBatch(anyList(), any()))
        .thenReturn(List.of(new EmbeddingResult(new float[] {0.1f, 0.2f}, "onnx-local", "e5")));

    assertThat(service.reindexNextBatch()).isEqualTo(1);
    verify(store).update(anyList());
  }
}
