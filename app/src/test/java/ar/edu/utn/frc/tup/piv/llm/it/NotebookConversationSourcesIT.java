package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSelectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceSelection;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Selección de fuentes de cada conversación (V281) con Postgres real: la
 * conversación por defecto y cada una guardan la suya, ninguna se ve entre
 * alumnos ni entre cursos, «todo el material» (nulo) se distingue de «ninguno»
 * (vacío) y se van con su conversación y con la cohorte al archivarse. */
@DisplayName("Selección de fuentes por conversación del cuaderno")
class NotebookConversationSourcesIT extends AbstractIntegrationIT {
  @Autowired NotebookSelectionPort selections;
  @Autowired AgentChatConversationPort conversations;
  @Autowired NotebookSourcePort sources;
  @Autowired JdbcTemplate jdbc;

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID docA = UUID.randomUUID();
  private final UUID docB = UUID.randomUUID();
  private final UUID own = UUID.randomUUID();

  private int rows(UUID cohort) {
    return jdbc.queryForObject("select count(*) from llm.notebook_conversation_sources where course_cohort_id = ?",
        Integer.class, cohort);
  }

  @Test
  void theDefaultConversationAndEachOtherOneKeepTheirOwnSelection() {
    var parcial = conversations.create(course, student, "Parcial 1");
    var other = conversations.create(course, student, "Final");

    selections.save(course, student, null, new NotebookSourceSelection(List.of(docA), List.of()));
    selections.save(course, student, parcial.id(), new NotebookSourceSelection(List.of(docB, docA), List.of(own)));

    assertThat(selections.find(course, student, null)).contains(new NotebookSourceSelection(List.of(docA), List.of()));
    assertThat(selections.find(course, student, parcial.id()))
        .contains(new NotebookSourceSelection(List.of(docB, docA), List.of(own)));
    assertThat(selections.find(course, student, other.id())).isEmpty();
    assertThat(rows(course)).isEqualTo(2);
  }

  @Test
  void savingAgainReplacesInsteadOfAddingAndNullIsDifferentFromEmpty() {
    var conversation = conversations.create(course, student, "Repaso");
    selections.save(course, student, conversation.id(), new NotebookSourceSelection(List.of(docA), List.of(own)));
    selections.save(course, student, null, new NotebookSourceSelection(List.of(docA), List.of(own)));

    selections.save(course, student, conversation.id(), new NotebookSourceSelection(null, List.of()));
    selections.save(course, student, null, new NotebookSourceSelection(List.of(), List.of()));

    assertThat(selections.find(course, student, conversation.id()).orElseThrow().documentIds()).isNull();
    assertThat(selections.find(course, student, null).orElseThrow().documentIds()).isNotNull().isEmpty();
    assertThat(rows(course)).isEqualTo(2);
  }

  @Test
  void aSelectionBelongsToItsStudentAndCourseOnly() {
    var conversation = conversations.create(course, student, "Mía");
    selections.save(course, student, conversation.id(), new NotebookSourceSelection(List.of(docA), List.of(own)));
    selections.save(course, student, null, new NotebookSourceSelection(List.of(docB), List.of()));
    UUID other = UUID.randomUUID();

    assertThat(selections.find(course, other, null)).isEmpty();
    assertThat(selections.find(course, other, conversation.id())).isEmpty();
    assertThat(selections.find(UUID.randomUUID(), student, null)).isEmpty();
    selections.save(course, other, null, new NotebookSourceSelection(List.of(docA), List.of()));
    assertThat(selections.find(course, student, null).orElseThrow().documentIds()).containsExactly(docB);
  }

  @Test
  void deletingAConversationTakesItsSelectionAndArchivingTheCohortTakesAll() {
    UUID otherCourse = UUID.randomUUID();
    var doomed = conversations.create(course, student, "A borrar");
    selections.save(course, student, doomed.id(), new NotebookSourceSelection(List.of(docA), List.of()));
    selections.save(course, student, null, new NotebookSourceSelection(List.of(docB), List.of()));
    selections.save(otherCourse, student, null, new NotebookSourceSelection(List.of(docA), List.of()));

    assertThat(conversations.delete(doomed.id(), course, student)).isTrue();
    assertThat(rows(course)).isEqualTo(1);

    sources.deleteByCohort(course);
    sources.deleteByCohort(course);

    assertThat(rows(course)).isZero();
    assertThat(selections.find(otherCourse, student, null)).isPresent();
  }
}
