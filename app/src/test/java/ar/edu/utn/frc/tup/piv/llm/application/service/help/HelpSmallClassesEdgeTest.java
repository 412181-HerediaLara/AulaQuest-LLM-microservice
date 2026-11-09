package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.HelpIndexingConfiguration;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

/** Casos de borde de las clases chicas del módulo de ayuda. */
class HelpSmallClassesEdgeTest {

  private static HelpSearchResult hit(String feature, double similarity) {
    HelpSectionRef section = new HelpSectionRef(1, "Grupo " + feature, feature, "Titulo " + feature,
        HelpBlockType.PROCEDIMIENTO);
    return new HelpSearchResult(UUID.randomUUID(), UUID.randomUUID(), 1, 0, "c", section, similarity);
  }

  @Test
  void indexingExecutorRunsTasksOnADaemonThreadAndCanBeShutDown() throws InterruptedException {
    ExecutorService executor = new HelpIndexingConfiguration().helpIndexingExecutor();
    AtomicReference<Thread> thread = new AtomicReference<>();
    CountDownLatch done = new CountDownLatch(1);

    executor.execute(() -> {
      thread.set(Thread.currentThread());
      done.countDown();
    });

    assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(thread.get().getName()).isEqualTo("help-indexing");
    assertThat(thread.get().isDaemon()).isTrue();
    executor.shutdown();
    assertThat(executor.isShutdown()).isTrue();
  }

  @Test
  void cleanupWorkerReportsHowManySessionsWerePurged() {
    HelpChatSessionRepositoryPort repository = mock(HelpChatSessionRepositoryPort.class);
    when(repository.deleteExpired(any(Instant.class))).thenReturn(0, 3);
    var worker = new HelpSessionCleanupWorker(repository);

    assertThat(worker.purgeExpiredSessions()).isZero();
    assertThat(worker.purgeExpiredSessions()).isEqualTo(3);
  }

  @Test
  void anEmptyRankingIsNeverRelevantNorHasABest() {
    HelpFeatureRanking ranking = HelpFeatureRanking.of(List.of());

    assertThat(ranking.isRelevant(0.1)).isFalse();
    assertThat(ranking.isBest("1.1")).isFalse();
  }

  @Test
  void theRankingKeepsTheBestHitPerFeatureAndAnswersTheThresholdQuestions() {
    HelpFeatureRanking ranking = HelpFeatureRanking.of(
        List.of(hit("1.2", 0.5), hit("1.1", 0.9), hit("1.1", 0.4), hit("1.3", 0.85)));

    assertThat(ranking.best().section().featureNumber()).isEqualTo("1.1");
    assertThat(ranking.isRelevant(0.9)).isTrue();
    assertThat(ranking.isRelevant(0.95)).isFalse();
    assertThat(ranking.isBest("1.1")).isTrue();
    assertThat(ranking.isBest("1.2")).isFalse();
    assertThat(ranking.beatsClearly("1.2", 0.3)).isTrue();
    assertThat(ranking.beatsClearly("1.3", 0.3)).isFalse();
    assertThat(ranking.beatsClearly("9.9", 0.3)).isTrue();
  }

  @Test
  void closeCandidatesIncludeTheBestAndOnlyNearOnesAboveTheThreshold() {
    HelpFeatureRanking ranking = HelpFeatureRanking.of(
        List.of(hit("1.1", 0.9), hit("1.3", 0.85), hit("1.2", 0.5), hit("1.4", 0.84)));

    List<HelpFeatureRef> close = ranking.closeCandidates(0.1, 0.6, 5);
    List<HelpFeatureRef> limited = ranking.closeCandidates(0.1, 0.6, 1);

    assertThat(close).extracting(HelpFeatureRef::featureNumber).containsExactly("1.1", "1.3", "1.4");
    assertThat(limited).extracting(HelpFeatureRef::featureNumber).containsExactly("1.1");
  }

  @Test
  void extractorRejectsFewerThanFourBytes() {
    var extractor = new HelpPdfExtractor();

    assertThatThrownBy(() -> extractor.extractPages(new byte[] {'%', 'P', 'D'}))
        .isInstanceOf(HelpPdfValidationException.class);
  }

  @Test
  void extractorRejectsAPdfWithoutPages() throws IOException {
    byte[] empty;
    try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      document.save(out);
      empty = out.toByteArray();
    }

    assertThatThrownBy(() -> new HelpPdfExtractor().extractPages(empty))
        .isInstanceOf(HelpPdfExtractionException.class)
        .hasMessageContaining("no contiene páginas");
  }

  @Test
  void extractorWrapsAnUnparsablePdfKeepingTheCause() {
    byte[] garbage = "%PDF-1.4 esto no es un pdf valido".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);

    assertThatThrownBy(() -> new HelpPdfExtractor().extractPages(garbage))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("No se pudo procesar")
        .hasCauseInstanceOf(IOException.class);
  }

  @Test
  void closeCandidatesDropNearHitsBelowTheThreshold() {
    HelpFeatureRanking ranking = HelpFeatureRanking.of(List.of(hit("1.1", 0.9), hit("1.3", 0.85)));

    assertThat(ranking.closeCandidates(0.1, 0.95, 5)).extracting(HelpFeatureRef::featureNumber)
        .containsExactly("1.1");
  }
}
