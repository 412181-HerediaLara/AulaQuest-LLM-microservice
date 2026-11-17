package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookLabelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookLabel;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Etiquetas del cuaderno: se crean una sola vez por nombre, solo el dueño
 * las cambia y solo se asignan etiquetas propias. */
class NotebookLabelServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-16T12:00:00Z");
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", "00-trace-01");

  private final NotebookLabelPort port = mock(NotebookLabelPort.class);
  private NotebookLabelService service;

  @BeforeEach
  void setUp() {
    service = new NotebookLabelService(port);
  }

  @Test
  void creatingTheSameNameTwiceReturnsTheLabelThatIsAlreadyThere() {
    var existing = new NotebookLabel(UUID.randomUUID(), COURSE, STUDENT, "parcial", "#f00", AT);
    when(port.findByName(COURSE, STUDENT, "parcial")).thenReturn(Optional.of(existing));

    assertThat(service.create(COURSE, ACTOR, "  parcial  ", "#0f0")).isSameAs(existing);
    verify(port, never()).insert(any(), any(), any(), any());
  }

  @Test
  void aNewLabelIsTrimmedAndSavedForTheStudent() {
    var saved = new NotebookLabel(UUID.randomUUID(), COURSE, STUDENT, "final", null, AT);
    when(port.findByName(COURSE, STUDENT, "final")).thenReturn(Optional.empty());
    when(port.insert(COURSE, STUDENT, "final", null)).thenReturn(saved);

    assertThat(service.create(COURSE, ACTOR, " final ", null)).isSameAs(saved);
  }

  @Test
  void updatingOrDeletingALabelOfSomebodyElseIsANotFound() {
    UUID labelId = UUID.randomUUID();
    when(port.update(labelId, COURSE, STUDENT, "otro", null)).thenReturn(Optional.empty());
    when(port.delete(labelId, COURSE, STUDENT)).thenReturn(false);

    assertThatThrownBy(() -> service.update(COURSE, ACTOR, labelId, "otro", null))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.delete(COURSE, ACTOR, labelId)).isInstanceOf(CodedException.class);
  }

  @Test
  void assigningLabelsToASourceThatIsNotTheStudentsIsANotFound() {
    UUID sourceId = UUID.randomUUID();
    when(port.assign(sourceId, COURSE, STUDENT, List.of())).thenReturn(false);

    assertThatThrownBy(() -> service.assign(COURSE, ACTOR, sourceId, List.of()))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void listingAndResolvingTheNamesOfTheSourcesGoThroughThePort() {
    var label = new NotebookLabel(UUID.randomUUID(), COURSE, STUDENT, "parcial", null, AT);
    UUID sourceId = UUID.randomUUID();
    when(port.list(COURSE, STUDENT)).thenReturn(List.of(label));
    when(port.labelNamesBySources(COURSE, STUDENT, List.of(sourceId)))
        .thenReturn(Map.of(sourceId, List.of("parcial")));

    assertThat(service.list(COURSE, ACTOR)).containsExactly(label);
    assertThat(service.labelNamesBySources(COURSE, ACTOR, List.of(sourceId)))
        .containsEntry(sourceId, List.of("parcial"));
  }

  @Test
  void anUpdateKeepsTheNameWhenItIsNotSent() {
    UUID labelId = UUID.randomUUID();
    var saved = new NotebookLabel(labelId, COURSE, STUDENT, "parcial", "#0f0", AT);
    when(port.update(eq(labelId), eq(COURSE), eq(STUDENT), eq(null), eq("#0f0")))
        .thenReturn(Optional.of(saved));

    assertThat(service.update(COURSE, ACTOR, labelId, null, "#0f0")).isSameAs(saved);
  }
}
