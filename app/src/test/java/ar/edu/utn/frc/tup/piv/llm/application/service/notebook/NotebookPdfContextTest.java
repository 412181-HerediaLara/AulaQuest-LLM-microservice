package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceSelection;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotebookPdfContextTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT_ID = UUID.randomUUID();
  private static final UUID CONVERSATION = UUID.randomUUID();
  private static final CallerIdentity STUDENT = CallerIdentity.ofUser(STUDENT_ID, "r", null);
  private static final Slot SLOT = new Slot(COURSE, STUDENT_ID, "DAILY", LocalDate.of(2026, 11, 22), Lane.COURSE);

  private final NotebookSelectionService selections = mock(NotebookSelectionService.class);
  private final AgentChatSources materials = mock(AgentChatSources.class);
  private final NotebookRuntime runtime = mock(NotebookRuntime.class);
  private final AgentChatAllowance allowance = mock(AgentChatAllowance.class);
  private final NotebookLabelService labels = mock(NotebookLabelService.class);
  private final NotebookPdfProperties properties = new NotebookPdfProperties(true, 100, 1000);
  private final NotebookPdfContext context =
      new NotebookPdfContext(selections, materials, runtime, allowance, labels, properties);

  @Test
  void theLaneFollowsTheKeyThatAnswers() {
    assertThat(context.lane(COURSE, STUDENT)).isEqualTo(Lane.COURSE);
    when(runtime.studentKey(COURSE, STUDENT)).thenReturn(mock(StudentKeyUse.class));
    assertThat(context.lane(COURSE, STUDENT)).isEqualTo(Lane.STUDENT_KEY);
    assertThat(context.properties()).isSameAs(properties);
  }

  @Test
  void usesTheSelectionOfTheConversation() {
    UUID own = UUID.randomUUID();
    when(selections.get(COURSE, STUDENT, CONVERSATION)).thenReturn(
        new NotebookSourceSelection(List.of(), List.of(own)));
    when(runtime.readySourceIds(COURSE, STUDENT)).thenReturn(Set.of(own));
    when(materials.scope(COURSE, STUDENT)).thenReturn(mock(
        ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentMaterialScope.Scope.class));

    var selection = context.selection(COURSE, STUDENT, CONVERSATION);

    assertThat(selection.ownSources()).containsExactly(own);
    assertThat(selection.courseDocuments()).isEmpty();
  }

  @Test
  void anEmptySelectionHasNoPlanToBuild() {
    when(selections.get(COURSE, STUDENT, CONVERSATION)).thenReturn(
        new NotebookSourceSelection(List.of(), List.of()));
    when(runtime.readySourceIds(COURSE, STUDENT)).thenReturn(Set.of());
    when(materials.scope(COURSE, STUDENT)).thenReturn(mock(
        ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentMaterialScope.Scope.class));

    assertThatThrownBy(() -> context.selection(COURSE, STUDENT, CONVERSATION))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_PLAN_EMPTY);
  }

  @Test
  void otherSelectionFailuresAreLeftAsTheyAre() {
    when(selections.get(COURSE, STUDENT, CONVERSATION)).thenThrow(
        new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "x"));

    assertThatThrownBy(() -> context.selection(COURSE, STUDENT, CONVERSATION))
        .extracting(failure -> ((CodedException) failure).code())
        .isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND);
  }

  @Test
  void chargesEachInteractionAndGivesThemBackIfOneIsMissing() {
    when(allowance.consume(COURSE, STUDENT_ID, Lane.COURSE)).thenReturn(SLOT);

    var charge = context.charge(COURSE, STUDENT_ID, Lane.COURSE, 3);

    assertThat(charge).isEqualTo(new NotebookPdfJobPort.Charge("DAILY", SLOT.periodStart(), 3));
    verify(allowance, times(3)).consume(COURSE, STUDENT_ID, Lane.COURSE);

    when(allowance.consume(COURSE, STUDENT_ID, Lane.COURSE)).thenReturn(SLOT)
        .thenThrow(new CodedException(CatalogCodes.LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED, "x"));
    assertThatThrownBy(() -> context.charge(COURSE, STUDENT_ID, Lane.COURSE, 2)).isInstanceOf(CodedException.class);
    verify(allowance).release(SLOT);
  }

  @Test
  void releasesWhatWasChargedAndLabelsTheSource() {
    context.release(COURSE, STUDENT_ID, Lane.COURSE, new NotebookPdfJobPort.Charge("DAILY", SLOT.periodStart(), 2));
    verify(allowance, times(2)).release(SLOT);
    context.release(COURSE, STUDENT_ID, Lane.COURSE, null);

    UUID source = UUID.randomUUID();
    context.label(COURSE, STUDENT, source, List.of());
    verify(labels, never()).assign(any(), any(), any(), any());
    UUID label = UUID.randomUUID();
    context.label(COURSE, STUDENT, source, List.of(label));
    verify(labels).assign(eq(COURSE), eq(STUDENT), eq(source), eq(List.of(label)));
  }
}
