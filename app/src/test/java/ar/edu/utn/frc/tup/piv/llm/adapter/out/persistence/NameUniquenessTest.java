package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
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
    var repository = new RubricVersionRepository(jdbc, new ObjectMapper(), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());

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
    var repository = new RubricVersionRepository(jdbc, new ObjectMapper(), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());

    assertThatThrownBy(() -> repository.updateCoursePack(UUID.randomUUID(), UUID.randomUUID(), 1, "  ALGORITMOS ",
        List.of()))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_NAME_TAKEN));
  }

  @Test
  void institutionalNameIgnoresCaseAccentsAndSpaces() {
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(contains("llm.rubric_families"), any(RowMapper.class), eq(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID))).thenReturn((List) List.of("Plantilla Ética"));
    var repository = new JdbcInstitutionalRubricRepository(jdbc, mock(RubricVersionRepository.class), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());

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

  @Test
  void creatingAPackWithAVariantOfAnExistingNameIsRejectedBeforeInserting() {
    var jdbc = mock(JdbcTemplate.class);
    existing(jdbc, "llm.rubric_families", List.of("Álgebra"));
    var repository = new RubricVersionRepository(jdbc, new ObjectMapper(), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());

    assertThatThrownBy(() -> repository.createCoursePack(UUID.randomUUID(), " algebra ", List.of(),
        UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_RUBRIC_NAME_TAKEN));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test
  void creatingAPackWithAFreeNameInserts() {
    var jdbc = mock(JdbcTemplate.class);
    existing(jdbc, "llm.rubric_families", List.of("Otra"));
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    var repository = new RubricVersionRepository(jdbc, new ObjectMapper(), ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.scope());

    assertThat(repository.createCoursePack(UUID.randomUUID(), "Álgebra", List.of(), UUID.randomUUID()).name())
        .isEqualTo("Álgebra");
  }

  @SuppressWarnings("unchecked")
  private static JdbcTemplate jdbcWithPlatformSource(String sourceName, String courseNames) {
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(contains("f.scope = 'PLATFORM'"), any(RowMapper.class), any(Object[].class)))
        .thenAnswer(call -> {
          ResultSet rs = mock(ResultSet.class);
          when(rs.getObject("id", UUID.class)).thenReturn(UUID.randomUUID());
          when(rs.getString("name")).thenReturn(sourceName);
          return List.of(((RowMapper<?>) call.getArgument(1)).mapRow(rs, 0));
        });
    existing(jdbc, "scope = 'COURSE'", courseNames == null ? List.of() : List.of(courseNames));
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    return jdbc;
  }

  @Test
  void copyingAPlatformSetWhoseNameVariesFromACourseSetIsRejected() {
    var jdbc = jdbcWithPlatformSource("Casos Básicos", "casos  basicos");
    var repository = new CourseGoldenSetRepository(jdbc);

    assertThatThrownBy(() -> repository.copyPublishedPlatformVersion(UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_GOLDEN_SET_NAME_TAKEN));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test
  void copyingAPlatformSetWithTheLiteralNameLeavesItToTheIndex() {
    var jdbc = jdbcWithPlatformSource("Casos Básicos", "Casos Básicos");
    var repository = new CourseGoldenSetRepository(jdbc);
    when(jdbc.update(contains("golden_set_families"), any(Object[].class)))
        .thenThrow(new DuplicateKeyException("golden_set_families_course_name_active_unique"));

    assertThatThrownBy(() -> repository.copyPublishedPlatformVersion(UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID()))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  void copyingAPlatformSetWithAFreeNameCopiesIt() {
    var jdbc = jdbcWithPlatformSource("Casos Básicos", null);
    var repository = new CourseGoldenSetRepository(jdbc);

    assertThat(repository.copyPublishedPlatformVersion(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
        .isPresent();
  }
}
