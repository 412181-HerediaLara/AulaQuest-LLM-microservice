package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookLabel;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Las etiquetas se leen y se escriben siempre acotadas por organización,
 * curso y alumno, y asignar reemplaza las que hubiera. */
class JdbcNotebookLabelsTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID SOURCE = UUID.randomUUID();
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-16T12:00:00Z");

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final JdbcNotebookLabels labels = new JdbcNotebookLabels(jdbc, new FixedOrganizationScope());

  @Test
  @SuppressWarnings("unchecked")
  void itListsTheLabelsOfTheStudentInThatCourse() throws Exception {
    UUID id = UUID.randomUUID();
    var rs = mock(ResultSet.class);
    when(rs.getObject("id", UUID.class)).thenReturn(id);
    when(rs.getObject("course_cohort_id", UUID.class)).thenReturn(COURSE);
    when(rs.getObject("learner_id", UUID.class)).thenReturn(STUDENT);
    when(rs.getString("name")).thenReturn("parcial");
    when(rs.getString("color")).thenReturn("#f00");
    when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(AT);
    ArgumentCaptor<RowMapper<NotebookLabel>> mapper = ArgumentCaptor.forClass(RowMapper.class);
    when(jdbc.query(anyString(), mapper.capture(), any(Object[].class))).thenReturn(List.of());

    labels.list(COURSE, STUDENT);

    verify(jdbc).query(contains("from llm.notebook_labels"), any(RowMapper.class),
        eq(TestOrganization.ID), eq(COURSE), eq(STUDENT));
    assertThat(mapper.getValue().mapRow(rs, 0))
        .isEqualTo(new NotebookLabel(id, COURSE, STUDENT, "parcial", "#f00", AT));
  }

  @Test
  void itFindsTheLabelOnlyAmongTheOnesOfTheStudent() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

    assertThat(labels.findByName(COURSE, STUDENT, "parcial")).isEmpty();

    verify(jdbc).query(contains("lower(name) = lower(?)"), any(RowMapper.class),
        eq(TestOrganization.ID), eq(COURSE), eq(STUDENT), eq("parcial"));
  }

  @Test
  void itInsertsTheLabelForTheOrganizationOfTheRequest() {
    var saved = new NotebookLabel(UUID.randomUUID(), COURSE, STUDENT, "parcial", "#f00", AT);
    when(jdbc.queryForObject(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(saved);

    assertThat(labels.insert(COURSE, STUDENT, "parcial", "#f00")).isSameAs(saved);
  }

  @Test
  void deletingALabelOfAnotherStudentDeletesNothing() {
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);

    assertThat(labels.delete(UUID.randomUUID(), COURSE, STUDENT)).isFalse();
    verify(jdbc).update(contains("delete from llm.notebook_labels"), any(Object[].class));
  }

  @Test
  void assigningLabelsReplacesTheOnesTheSourceHad() {
    UUID labelId = UUID.randomUUID();
    when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);

    assertThat(labels.assign(SOURCE, COURSE, STUDENT, List.of(labelId))).isTrue();

    verify(jdbc).update(contains("delete from llm.notebook_source_labels"), eq(SOURCE));
    verify(jdbc).update(contains("insert into llm.notebook_source_labels"),
        eq(SOURCE), eq(TestOrganization.ID), eq(COURSE), eq(STUDENT), eq(labelId));
  }

  @Test
  void aSourceOfAnotherStudentIsNotAssigned() {
    when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(0);

    assertThat(labels.assign(SOURCE, COURSE, STUDENT, List.of(UUID.randomUUID()))).isFalse();

    verify(jdbc, never()).update(contains("insert into llm.notebook_source_labels"),
        any(), any(), any(), any(), any());
  }

  @Test
  void withoutSourcesThereIsNothingToResolveAndNothingIsQueried() {
    assertThat(labels.labelNamesBySources(COURSE, STUDENT, List.of())).isEmpty();
    assertThat(labels.labelNamesBySources(COURSE, STUDENT, null)).isEmpty();

    verify(jdbc, never()).query(anyString(),
        any(org.springframework.jdbc.core.RowCallbackHandler.class), any(Object[].class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void everySourceAskedHasAKeyAndTheQueryIsScopedToTheStudent() throws Exception {
    var rs = mock(ResultSet.class);
    when(rs.getObject("source_id", UUID.class)).thenReturn(SOURCE);
    when(rs.getString("name")).thenReturn("parcial");
    ArgumentCaptor<org.springframework.jdbc.core.RowCallbackHandler> handler =
        ArgumentCaptor.forClass(org.springframework.jdbc.core.RowCallbackHandler.class);
    org.mockito.Mockito.doNothing().when(jdbc)
        .query(anyString(), handler.capture(), any(Object[].class));

    var result = labels.labelNamesBySources(COURSE, STUDENT, List.of(SOURCE));
    handler.getValue().processRow(rs);

    assertThat(result).containsEntry(SOURCE, List.of("parcial"));
    verify(jdbc).query(contains("join llm.notebook_labels l"),
        any(org.springframework.jdbc.core.RowCallbackHandler.class),
        eq(TestOrganization.ID), eq(COURSE), eq(STUDENT), eq(SOURCE));
  }
}
