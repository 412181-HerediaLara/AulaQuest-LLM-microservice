package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookChunkSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.sql.ResultSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** La búsqueda de las fuentes propias solo mira fragmentos del alumno, de su
 * cohorte y del mismo modelo de embeddings. */
class JdbcNotebookChunkSearchTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID SOURCE = UUID.randomUUID();
  private static final String MODEL = "fake:fake-embedding-768";
  private static final float[] VECTOR = {0.1f, 0.2f, 0.3f};

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final JdbcNotebookChunkSearch search = new JdbcNotebookChunkSearch(jdbc,
      new FixedOrganizationScope());

  @Test
  void itSearchesOnlyTheStudentsReadySourcesOfTheCohort() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

    search.search(new NotebookChunkSearchPort.Query(COURSE, STUDENT, VECTOR, 5, Set.of(SOURCE), MODEL));

    verify(jdbc).query(contains("c.course_cohort_id = ? and c.learner_id = ?"),
        any(RowMapper.class), any(Object[].class));
    verify(jdbc).query(contains("s.state = 'READY'"), any(RowMapper.class), any(Object[].class));
    verify(jdbc).query(contains("s.embedding_model = ?"), any(RowMapper.class), any(Object[].class));
    verify(jdbc).query(contains("c.source_id in (?)"), any(RowMapper.class), any(Object[].class));
  }

  @Test
  void theOrganizationCourseLearnerAndModelAreAlwaysBound() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

    search.search(new NotebookChunkSearchPort.Query(COURSE, STUDENT, VECTOR, 5, Set.of(SOURCE), MODEL));

    ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).query(anyString(), any(RowMapper.class), args.capture());
    assertThat(args.getValue()).contains(TestOrganization.ID, COURSE, STUDENT, MODEL);
  }

  @Test
  void withoutAllowedSourcesOrAVectorThereIsNothingToSearch() {
    assertThat(search.search(new NotebookChunkSearchPort.Query(COURSE, STUDENT, VECTOR, 5, Set.of(), MODEL))).isEmpty();
    assertThat(search.search(new NotebookChunkSearchPort.Query(COURSE, STUDENT, VECTOR, 0, Set.of(SOURCE), MODEL))).isEmpty();
    assertThat(search.search(new NotebookChunkSearchPort.Query(COURSE, STUDENT, null, 5, Set.of(SOURCE), MODEL))).isEmpty();
  }

  @Test
  @SuppressWarnings("unchecked")
  void itMapsTheChunkWithItsSourceAndScore() throws Exception {
    UUID chunkId = UUID.randomUUID();
    var rs = mock(ResultSet.class);
    when(rs.getObject("id", UUID.class)).thenReturn(chunkId);
    when(rs.getObject("source_id", UUID.class)).thenReturn(SOURCE);
    when(rs.getString("source_name")).thenReturn("Mi resumen");
    when(rs.getInt("page_number")).thenReturn(2);
    when(rs.getInt("chunk_index")).thenReturn(3);
    when(rs.getString("content")).thenReturn("Una pila es LIFO.");
    when(rs.getDouble("similarity_score")).thenReturn(0.87);
    ArgumentCaptor<RowMapper<DocumentChunk>> mapper = ArgumentCaptor.forClass(RowMapper.class);
    when(jdbc.query(anyString(), mapper.capture(), any(Object[].class))).thenReturn(List.of());

    search.search(new NotebookChunkSearchPort.Query(COURSE, STUDENT, VECTOR, 5, Set.of(SOURCE), MODEL));

    DocumentChunk chunk = mapper.getValue().mapRow(rs, 0);
    assertThat(chunk.id()).isEqualTo(chunkId);
    assertThat(chunk.documentId()).isEqualTo(SOURCE);
    assertThat(chunk.courseCohortId()).isEqualTo(COURSE);
    assertThat(chunk.documentName()).isEqualTo("Mi resumen");
    assertThat(chunk.pageNumber()).isEqualTo(2);
    assertThat(chunk.chunkIndex()).isEqualTo(3);
    assertThat(chunk.contentText()).isEqualTo("Una pila es LIFO.");
    assertThat(chunk.similarityScore()).isEqualTo(0.87);
  }

  @Test
  void withoutAModelTheFilterIsNotApplied() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

    search.search(new NotebookChunkSearchPort.Query(COURSE, STUDENT, VECTOR, 5, Set.of(SOURCE), null));

    verify(jdbc).query(contains("s.embedding_model = ? or ? is null"),
        any(RowMapper.class), any(Object[].class));
  }
}
