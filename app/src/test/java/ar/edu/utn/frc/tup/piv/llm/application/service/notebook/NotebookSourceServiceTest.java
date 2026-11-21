package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

/** Sumar, renombrar, reintentar y borrar fuentes propias: privadas del alumno,
 * con tope, sin duplicados y sin gastar nada. */
class NotebookSourceServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", "00-trace-01");

  private final NotebookSourcePort port = mock(NotebookSourcePort.class);
  private final NotebookCourseSettingsPort courseSettings = mock(NotebookCourseSettingsPort.class);
  private NotebookSourceService service;

  @BeforeEach
  void setUp() {
    service = new NotebookSourceService(port, NotebookSourceServiceTest::publicOnly,
        org.springframework.transaction.support.TransactionOperations.withoutTransaction(),
        new NotebookFileGate(NotebookCourseSettingsFixtures.service(courseSettings, new NotebookCourseBounds(
        new NotebookCoursePolicy(new NotebookFileLimits(1000, 5), new NotebookInteractionRule(40, InteractionPeriod.DAILY)),
        new NotebookFileLimits(5000, 50),
        java.util.Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000)), true), port,
        new NotebookSettings(true, true, 2, 1000)));
    when(courseSettings.find(any())).thenReturn(Optional.empty());
    when(port.findByHash(any(), any(), anyString())).thenReturn(Optional.empty());
    when(port.insert(any())).thenAnswer(call -> saved(call.getArgument(0)));
  }

  // Sin DNS: el guard real tiene sus propias pruebas; acá solo cuenta que se use.
  private static java.net.URI publicOnly(String url) {
    java.net.URI uri = java.net.URI.create(url);
    if (uri.getHost() == null || !uri.getScheme().startsWith("http") || uri.getHost().equals("localhost")
        || uri.getHost().startsWith("10.") || uri.getHost().startsWith("127.")) {
      throw new IllegalArgumentException("no es pública");
    }
    return uri;
  }

  private static NotebookSource saved(NotebookSourcePort.NewSource source) {
    return new NotebookSource(UUID.randomUUID(), source.courseCohortId(), source.learnerId(), source.kind(),
        source.name(), source.sourceUrl(), NotebookSourceState.QUEUED, null, OffsetDateTime.now(), false);
  }

  private static NotebookSource existing(NotebookSourceState state, String code) {
    return new NotebookSource(UUID.randomUUID(), COURSE, STUDENT, NotebookSourceKind.FILE, "a.pdf", null, state,
        code, OffsetDateTime.now(), false);
  }

  @Test
  void aFileIsQueuedWithItsHashTypeBytesAndTheRequestTrace() {
    var source = service.addFile(COURSE, ACTOR, "C:\\x\\Apunte.PDF", new byte[] {1, 2, 3});

    assertThat(source.state()).isEqualTo(NotebookSourceState.QUEUED);
    assertThat(source.name()).isEqualTo("Apunte.PDF");
    ArgumentCaptor<NotebookSourcePort.NewSource> sent = ArgumentCaptor.forClass(NotebookSourcePort.NewSource.class);
    verify(port).insert(sent.capture());
    assertThat(sent.getValue().content().hash()).hasSize(64);
    assertThat(sent.getValue().content().mediaType()).isEqualTo("application/pdf");
    assertThat(sent.getValue().content().bytes()).containsExactly(1, 2, 3);
    assertThat(sent.getValue().trace().requestId()).isEqualTo("req-1");
    assertThat(sent.getValue().learnerId()).isEqualTo(STUDENT);
  }

  @Test
  void aFileThatIsNotAcceptedEmptyOrTooBigIsRefusedBeforeAnythingIsSaved() {
    assertThatThrownBy(() -> service.addFile(COURSE, ACTOR, "foto.png", new byte[] {1}))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE));
    assertThatThrownBy(() -> service.addFile(COURSE, ACTOR, "a.pdf", new byte[0]))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.addFile(COURSE, ACTOR, "a.pdf", null)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.addFile(COURSE, ACTOR, "a.pdf", new byte[1001]))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_FILE_TOO_LARGE));
    verify(port, never()).insert(any());
  }

  @Test
  void theSameContentTwiceReturnsTheSourceThatIsAlreadyThere() {
    var already = existing(NotebookSourceState.READY, null);
    when(port.findByHash(any(), any(), anyString())).thenReturn(Optional.of(already));

    assertThat(service.addFile(COURSE, ACTOR, "a.pdf", new byte[] {1})).isSameAs(already);
    verify(port, never()).insert(any());
  }

  @Test
  void aDuplicateUnderTheLockIsNotRetriedInTheAbortedTransaction() {
    org.mockito.Mockito.doThrow(new DuplicateKeyException("dup")).when(port).insert(any());

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.addFile(COURSE, ACTOR, "a.pdf", new byte[] {1}))
        .isInstanceOf(DuplicateKeyException.class);
    verify(port, org.mockito.Mockito.times(1)).findByHash(any(), any(), anyString());
  }

  @Test
  void theCourseCanRaiseTheSizeOfEachFileUpToWhatTheTeacherSet() {
    when(courseSettings.find(COURSE)).thenReturn(Optional.of(new NotebookCourseSettingsPort.Stored(
        new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(2000L, null),
            NotebookInteractionRule.Overrides.NONE), UUID.randomUUID(), OffsetDateTime.now())));

    assertThat(service.addFile(COURSE, ACTOR, "a.pdf", new byte[1500]).state()).isEqualTo(NotebookSourceState.QUEUED);
    assertThatThrownBy(() -> service.addFile(COURSE, ACTOR, "b.pdf", new byte[2001]))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_FILE_TOO_LARGE);
          assertThat(e.params()).containsEntry("maxFileBytes", 2000L);
        });
    assertThat(service.fileLimits(COURSE)).isEqualTo(new NotebookFileLimits(2000, 5));
  }

  @Test
  void anyKindOfFileCountsTowardsTheFileCapButLinksDoNot() {
    when(port.countByKind(COURSE, STUDENT, NotebookSourceKind.FILE)).thenReturn(5);

    assertThatThrownBy(() -> service.addFile(COURSE, ACTOR, "planilla.xlsx", new byte[] {1}))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_FILE_LIMIT_REACHED);
          assertThat(e.params()).containsEntry("maxFiles", 5);
        });
    verify(port, never()).insert(any());
    assertThat(service.addLink(COURSE, ACTOR, "https://example.org/pilas").kind()).isEqualTo(NotebookSourceKind.LINK);
  }

  @Test
  void thirtyFilesDoNotLeaveALinkOrANoteWithoutRoom() {
    when(courseSettings.find(COURSE)).thenReturn(Optional.of(new NotebookCourseSettingsPort.Stored(
        new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, 30),
            NotebookInteractionRule.Overrides.NONE), UUID.randomUUID(), OffsetDateTime.now())));
    when(port.count(COURSE, STUDENT)).thenReturn(29);
    when(port.countByKind(COURSE, STUDENT, NotebookSourceKind.FILE)).thenReturn(29);

    assertThat(service.addFile(COURSE, ACTOR, "treinta.pdf", new byte[] {1}).state())
        .isEqualTo(NotebookSourceState.QUEUED);
    assertThat(service.addLink(COURSE, ACTOR, "https://example.org/pilas").kind()).isEqualTo(NotebookSourceKind.LINK);
    assertThat(service.maxLinksAndNotes()).isEqualTo(2);
  }

  @Test
  void linksAndNotesHaveTheirOwnLimitApartFromTheFiles() {
    // Global de links y notas: 2. Tiene 1 archivo y 2 links: el tercer link no entra.
    when(port.count(COURSE, STUDENT)).thenReturn(3);
    when(port.countByKind(COURSE, STUDENT, NotebookSourceKind.FILE)).thenReturn(1);

    assertThatThrownBy(() -> service.addLink(COURSE, ACTOR, "https://example.org/colas"))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_LIMIT_REACHED);
          assertThat(e.params()).containsEntry("maxLinksAndNotes", 2).containsEntry("maxOwnSources", 7);
        });
    assertThat(service.addFile(COURSE, ACTOR, "a.pdf", new byte[] {1}).state()).isEqualTo(NotebookSourceState.QUEUED);
  }

  @Test
  void aLinkIsAPageOrAYouTubeVideoAndMustBePublic() {
    var page = service.addLink(COURSE, ACTOR, " https://example.com/apuntes/pila ");
    var video = service.addLink(COURSE, ACTOR, "https://www.youtube.com/watch?v=dQw4w9WgXcQ");

    assertThat(page.kind()).isEqualTo(NotebookSourceKind.LINK);
    assertThat(page.name()).isEqualTo("example.com/apuntes/pila");
    assertThat(video.kind()).isEqualTo(NotebookSourceKind.VIDEO);
    for (String bad : new String[] {"", "no es una url", "ftp://example.com/a", "http://localhost/admin",
        "http://127.0.0.1/x", "http://10.0.0.5/x"}) {
      assertThatThrownBy(() -> service.addLink(COURSE, ACTOR, bad)).as(bad)
          .isInstanceOfSatisfying(CodedException.class,
              e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE));
    }
    assertThatThrownBy(() -> service.addLink(COURSE, ACTOR, null)).isInstanceOf(CodedException.class);
  }

  @Test
  void renamingGetsAndDeletingOnlyWorkOnTheStudentsOwnSources() {
    UUID id = UUID.randomUUID();
    var renamed = existing(NotebookSourceState.READY, null);
    when(port.rename(id, COURSE, STUDENT, "Resumen")).thenReturn(true);
    when(port.find(id, COURSE, STUDENT)).thenReturn(Optional.of(renamed));
    when(port.delete(id, COURSE, STUDENT)).thenReturn(true);

    assertThat(service.rename(COURSE, ACTOR, id, "  Resumen ")).isSameAs(renamed);
    assertThat(service.get(COURSE, ACTOR, id)).isSameAs(renamed);
    service.delete(COURSE, ACTOR, id);

    UUID other = UUID.randomUUID();
    for (Runnable ajena : List.<Runnable>of(() -> service.rename(COURSE, ACTOR, other, "x"),
        () -> service.get(COURSE, ACTOR, other), () -> service.delete(COURSE, ACTOR, other))) {
      assertThatThrownBy(ajena::run).isInstanceOfSatisfying(CodedException.class,
          e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND));
    }
  }

  @Test
  void onlyAFailedSourceWithAFailureThatCanPassIsRetried() {
    var retryable = existing(NotebookSourceState.FAILED, "SOURCE_UNREACHABLE");
    var done = existing(NotebookSourceState.READY, null);
    var terminal = existing(NotebookSourceState.FAILED, "INVALID_FILE");
    for (var source : List.of(retryable, done, terminal)) {
      when(port.find(source.id(), COURSE, STUDENT)).thenReturn(Optional.of(source));
    }
    when(port.requeue(retryable.id(), COURSE, STUDENT)).thenReturn(true);

    assertThat(service.retry(COURSE, ACTOR, retryable.id())).isSameAs(retryable);
    for (var source : List.of(done, terminal)) {
      assertThatThrownBy(() -> service.retry(COURSE, ACTOR, source.id())).isInstanceOfSatisfying(
          CodedException.class, e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_RETRYABLE));
    }
    verify(port, never()).requeue(done.id(), COURSE, STUDENT);
  }

  @Test
  void listingAndArchivingTheCourseGoThroughThePort() {
    when(port.list(COURSE, STUDENT)).thenReturn(List.of(existing(NotebookSourceState.READY, null)));
    when(port.deleteByCohort(COURSE)).thenReturn(7);

    assertThat(service.list(COURSE, ACTOR)).hasSize(1);
    assertThat(service.deleteCohort(COURSE)).isEqualTo(7);
  }

  @Test
  void theOwnerIsLockedBeforeCheckingTheLimitAndTheDuplicate() {
    service.addLink(COURSE, ACTOR, "https://example.com/apunte");

    var order = org.mockito.Mockito.inOrder(port);
    order.verify(port).lockOwner(COURSE, STUDENT);
    order.verify(port).findByHash(any(), any(), anyString());
    order.verify(port).count(COURSE, STUDENT);
    order.verify(port).insert(any());
  }
}
