package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class NameUniquenessTest {

  @SuppressWarnings("unchecked")
  private static void existing(JdbcTemplate jdbc, String sql, List<?> names) {
    when(jdbc.query(contains(sql), any(RowMapper.class), any(Object[].class))).thenReturn((List) names);
  }

  @Test
  void coursePackNameIgnoresCaseAccentsAndSpaces() {
    var jdbc = mock(JdbcTemplate.class);
    existing(jdbc, "llm.rubric_families", List.of("Rúbrica  de Código"));
    var repository = new RubricVersionRepository(jdbc, new ObjectMapper());

    assertThat(repository.courseFamilyNameTaken(UUID.randomUUID(), "rubrica de codigo")).isTrue();
    assertThat(repository.courseFamilyNameTaken(UUID.randomUUID(), "Otra")).isFalse();
  }

  @Test
  void renamingAPackToAnotherFamilyNameIsRejected() {
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    existing(jdbc, "select family_id", List.of());
    when(jdbc.query(contains("select family_id"), any(RowMapper.class), any(Object[].class)))
        .thenReturn(List.of(UUID.randomUUID()));
    existing(jdbc, "llm.rubric_families\n", List.of("Algoritmos"));
    var repository = new RubricVersionRepository(jdbc, new ObjectMapper());

    assertThatThrownBy(() -> repository.updateCoursePack(UUID.randomUUID(), UUID.randomUUID(), 1, "  ALGORITMOS ",
        List.of()))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_NAME_TAKEN));
  }

  @Test
  void institutionalNameIgnoresCaseAccentsAndSpaces() {
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(contains("llm.rubric_families"), any(RowMapper.class))).thenReturn((List) List.of("Plantilla Ética"));
    var repository = new JdbcInstitutionalRubricRepository(jdbc, mock(RubricVersionRepository.class));

    assertThat(repository.nameTaken("plantilla   etica")).isTrue();
    assertThat(repository.nameTaken("Otra")).isFalse();
  }

  @Test
  void courseGoldenSetNameIgnoresCaseAccentsAndSpaces() {
    var jdbc = mock(JdbcTemplate.class);
    existing(jdbc, "golden_set_families", List.of("Casos Básicos"));
    var repository = new CourseGoldenSetRepository(jdbc);

    assertThatThrownBy(() -> repository.createDraft(UUID.randomUUID(), "casos  basicos", UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_GOLDEN_SET_NAME_TAKEN));
  }
}
