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
  private final PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(jdbc, SectionAvailabilityFilter.disabled());

  // Registro 2026-11-14: los fragmentos de un documento activo de la cohorte, en orden y con tope.
  @Test
  void chunkTextsReadsTheDocumentOfTheCohortInOrderWithALimit() {
    UUID cohort = UUID.randomUUID();
    UUID doc = UUID.randomUUID();
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    when(jdbc.queryForList(sql.capture(), ArgumentMatchers.eq(String.class),
        ArgumentMatchers.eq(cohort), ArgumentMatchers.eq(doc), ArgumentMatchers.eq(50)))
        .thenReturn(List.of("uno", "dos"));

    assertThat(adapter.chunkTexts(cohort, doc, 50)).containsExactly("uno", "dos");
    assertThat(sql.getValue())
        .contains("d.active = true", "d.course_cohort_id = ?", "order by c.chunk_index", "limit ?");
  }

  @Test
  void chunkTextsReturnsEmptyWhenTheInputsAreIncomplete() {
    assertThat(adapter.chunkTexts(null, UUID.randomUUID(), 5)).isEmpty();
    assertThat(adapter.chunkTexts(UUID.randomUUID(), null, 5)).isEmpty();
    assertThat(adapter.chunkTexts(UUID.randomUUID(), UUID.randomUUID(), 0)).isEmpty();
    verifyNoInteractions(jdbc);
  }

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
        .contains("c.content_tsv @@ to_tsquery('spanish', ?)")
        .doesNotContain("lexical_language")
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

  // Registro 2026-11-17 y revisión del PR #515: con el interruptor, cada idioma se compara con su
  // configuración como constante (una rama del OR por idioma) para que Postgres use el GIN.
  @Test
  void byLanguageEachLanguageIsComparedWithItsOwnConfiguration() {
    PgLexicalIndexAdapter byLanguage = new PgLexicalIndexAdapter(jdbc, true);
    UUID cohort = UUID.randomUUID();
    UUID doc = UUID.randomUUID();
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
    when(jdbc.query(sql.capture(), ArgumentMatchers.<RowMapper<Object>>any(), params.capture()))
        .thenReturn(List.of());

    assertThat(byLanguage.searchTopK(cohort, List.of(doc), "pila", 3)).isEmpty();

    assertThat(sql.getValue())
        .contains("(c.lexical_language = 'es' and c.content_tsv @@ plainto_tsquery('spanish', ?))"
            + " or (c.lexical_language = 'en' and c.content_tsv @@ plainto_tsquery('english', ?))"
            + " or (c.lexical_language = 'pt' and c.content_tsv @@ plainto_tsquery('portuguese', ?))")
        .contains("ts_rank_cd(c.content_tsv, case c.lexical_language"
            + " when 'es' then plainto_tsquery('spanish', ?)")
        .doesNotContain("::regconfig");
    assertThat(params.getValue())
        .containsExactly("pila", "pila", "pila", cohort, doc, "pila", "pila", "pila", 3);
  }

  @Test
  void withoutTheSwitchTheTutorSearchIsTheSpanishOneOfAlways() {
    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<Object[]> params = ArgumentCaptor.forClass(Object[].class);
    when(jdbc.query(sql.capture(), ArgumentMatchers.<RowMapper<Object>>any(), params.capture()))
        .thenReturn(List.of());

    assertThat(adapter.searchTopK(UUID.randomUUID(), List.of(UUID.randomUUID()), "pila", 3))
        .isEmpty();
    assertThat(sql.getValue())
        .contains("c.content_tsv @@ plainto_tsquery('spanish', ?)")
        .doesNotContain("lexical_language");
    assertThat(params.getValue()).hasSize(5);
  }

  // Revisión del PR #515: un fragmento sumado después (la descripción de un diagrama) toma el
  // idioma del documento.
  @Test
  void alignLanguageGivesTheNewChunksTheLanguageOfTheDocument() {
    UUID doc = UUID.randomUUID();

    adapter.alignLanguage(doc);
    adapter.alignLanguage(null);

    verify(jdbc).update("update llm.rag_chunks c set lexical_language = o.language from (select"
        + " lexical_language as language from llm.rag_chunks where document_id = ? and"
        + " lexical_language <> 'es' limit 1) o where c.document_id = ?"
        + " and c.lexical_language <> o.language", doc, doc);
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
