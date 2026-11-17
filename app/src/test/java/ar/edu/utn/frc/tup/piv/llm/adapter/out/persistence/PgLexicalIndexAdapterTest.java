package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalLanguage;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class PgLexicalIndexAdapterTest {

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(jdbc);

  @Test
  void searchReturnsEmptyWhenTheInputsAreIncomplete() {
    assertThat(adapter.searchTopK(null, List.of(UUID.randomUUID()), "consulta", 5)).isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), null, "consulta", 5)).isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(), "consulta", 5)).isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(UUID.randomUUID()), null, 5))
        .isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(UUID.randomUUID()), "   ", 5))
        .isEmpty();
    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(UUID.randomUUID()), "consulta", 0))
        .isEmpty();
  }

  // Paso 6 del léxico: sin cohorte, documentos, términos o top-k no se consulta la base. Un
  // enunciado que solo tiene signos tampoco llega a to_tsquery.
  @Test
  void anyTermSearchReturnsEmptyWhenTheInputsAreIncompleteOrHaveNoTerms() {
    List<UUID> docs = List.of(UUID.randomUUID());
    assertThat(adapter.searchAnyTermTopK(null, docs, "consulta", 5)).isEmpty();
    assertThat(adapter.searchAnyTermTopK(UUID.randomUUID(), null, "consulta", 5)).isEmpty();
    assertThat(adapter.searchAnyTermTopK(UUID.randomUUID(), List.of(), "consulta", 5)).isEmpty();
    assertThat(adapter.searchAnyTermTopK(UUID.randomUUID(), docs, null, 5)).isEmpty();
    assertThat(adapter.searchAnyTermTopK(UUID.randomUUID(), docs, "¿? & | ! :()", 5)).isEmpty();
    assertThat(adapter.searchAnyTermTopK(UUID.randomUUID(), docs, "consulta", 0)).isEmpty();
    verifyNoInteractions(jdbc);
  }

  // La consulta usa to_tsquery con los términos saneados unidos con OR, y el mismo aislamiento
  // por cohorte y documento activo que searchTopK.
  @Test
  void anyTermSearchSendsTheSanitizedTermsJoinedWithOr() {
    UUID cohort = UUID.randomUUID();
    UUID doc = UUID.randomUUID();
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
    when(jdbc.query(sql.capture(), ArgumentMatchers.<RowMapper<Object>>any(), params.capture()))
        .thenReturn(List.of());

    assertThat(adapter.searchAnyTermTopK(cohort, List.of(doc), "¿Pila & (cola)?", 3)).isEmpty();

    assertThat(sql.getValue())
        .contains("to_tsquery((case c.lexical_language when 'en' then 'english'::regconfig"
            + " when 'pt' then 'portuguese'::regconfig else 'spanish'::regconfig end), ?)")
        .contains("d.active = true and d.course_cohort_id = ?")
        .doesNotContain("plainto_tsquery");
    assertThat(params.getValue()).containsExactly("pila | cola", cohort, doc, "pila | cola", 3);
  }

  // Revisión del PR #456: el adaptador de producción sobrescribe la búsqueda nueva; si no, el
  // default del puerto exigiría todos los términos aunque el interruptor esté encendido.
  @Test
  void thePostgresAdapterOverridesTheAnyTermSearch() throws NoSuchMethodException {
    assertThat(PgLexicalIndexAdapter.class.getMethod("searchAnyTermTopK", UUID.class, List.class,
        String.class, int.class).getDeclaringClass()).isEqualTo(PgLexicalIndexAdapter.class);
  }

  // Registro 2026-11-17: la búsqueda del tutor también analiza la consulta en el idioma de cada
  // fragmento; con todo en español es la consulta de siempre.
  @Test
  void theTutorSearchUsesTheLanguageOfEachChunk() {
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
    when(jdbc.query(sql.capture(), ArgumentMatchers.<RowMapper<Object>>any(), params.capture()))
        .thenReturn(List.of());

    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(UUID.randomUUID()), "pila", 3))
        .isEmpty();
    assertThat(sql.getValue())
        .contains("plainto_tsquery((case c.lexical_language")
        .doesNotContain("('spanish', ?)");
  }

  // El idioma se reescribe en los fragmentos del documento y Postgres regenera su tsvector.
  @Test
  void setLanguageRewritesTheLanguageOfTheDocumentChunks() {
    UUID doc = UUID.randomUUID();

    adapter.setLanguage(doc, LexicalLanguage.EN);

    verify(jdbc).update(
        "update llm.rag_chunks set lexical_language = ? where document_id = ?"
            + " and lexical_language <> ?", "en", doc, "en");
  }

  @Test
  void setLanguageWithoutDocumentOrLanguageDoesNothing() {
    adapter.setLanguage(null, LexicalLanguage.EN);
    adapter.setLanguage(UUID.randomUUID(), null);

    verifyNoInteractions(jdbc);
  }

  @Test
  void indexAndDeleteAreNoOpsForTheGeneratedColumn() {
    // Bajo la Opción B del ADR-025 el artefacto léxico es una columna generada.
    adapter.indexChunks(UUID.randomUUID(), List.of());
    adapter.deleteChunks(UUID.randomUUID());

    verifyNoInteractions(jdbc);
  }
}
