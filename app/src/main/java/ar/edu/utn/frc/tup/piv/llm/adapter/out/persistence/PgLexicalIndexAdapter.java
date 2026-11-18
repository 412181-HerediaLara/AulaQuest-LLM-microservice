package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.AnyTermQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalIndexPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalLanguage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalScoreNormalizer;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Adaptador léxico con FTS nativo de PostgreSQL (LLM-EP09-H10, T2):
 * {@code tsvector} generado + GIN sobre {@code llm.rag_chunks} (Opción B del
 * ADR-025), con el score normalizado UNA vez a {@code [0,1]} en el dominio
 * ({@link LexicalScoreNormalizer}). El aislamiento por cohorte va en el servidor
 * por JOIN con {@code rag_documents} ({@code course_cohort_id} + {@code active}),
 * igual que el retrieval vectorial: nunca cruza cohortes. */
@Repository
public class PgLexicalIndexAdapter implements LexicalIndexPort, LexicalSearchPort {

  /** Configuración de texto de siempre: la del español. */
  private static final String SPANISH = "'" + LexicalLanguage.ES.textSearchConfig() + "'";

  /** Capacidad inicial de la expresión de ranking por idioma. */
  private static final int RANK_CASE_INITIAL_CAPACITY = 256;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Corte por ventana de disponibilidad de las secciones (SDD 18). */
  private final SectionAvailabilityFilter availability;

  /** Si la consulta se analiza en el idioma de cada fragmento (registro
   * 2026-11-17, {@code llm.rag.index.lexical.by-language}). */
  private final boolean byLanguage;

  /** Búsqueda en español y sin corte de disponibilidad, como antes de ambas features.
   * @param jdbcParam plantilla JDBC del datasource propio del servicio */
  public PgLexicalIndexAdapter(JdbcTemplate jdbcParam) {
    this(jdbcParam, SectionAvailabilityFilter.disabled(), false);
  }

  /** Búsqueda en español con corte por ventana de disponibilidad.
   * @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param availabilityParam corte por ventana de disponibilidad */
  public PgLexicalIndexAdapter(JdbcTemplate jdbcParam, SectionAvailabilityFilter availabilityParam) {
    this(jdbcParam, availabilityParam, false);
  }

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param byLanguageParam si la consulta usa el idioma de cada fragmento */
  public PgLexicalIndexAdapter(JdbcTemplate jdbcParam, boolean byLanguageParam) {
    this(jdbcParam, SectionAvailabilityFilter.disabled(), byLanguageParam);
  }

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param availabilityParam corte por ventana de disponibilidad
   * @param byLanguageParam si la consulta usa el idioma de cada fragmento */
  @Autowired
  public PgLexicalIndexAdapter(JdbcTemplate jdbcParam,
      SectionAvailabilityFilter availabilityParam,
      @Value("${llm.rag.index.lexical.by-language:false}") boolean byLanguageParam) {
    this.jdbc = jdbcParam;
    this.availability = availabilityParam;
    this.byLanguage = byLanguageParam;
  }

  /** No-op bajo la Opción B del ADR-025: {@code content_tsv} es una columna
   * generada que se mantiene sola al insertar la fila del fragmento (la escribe
   * {@code VectorStorePort}); este método es el punto de extensión para un motor
   * externo (Lucene) que sí requiera indexación explícita.
   * @param documentId documento cuyos fragmentos se indexan
   * @param chunks fragmentos a indexar */
  @Override
  public void indexChunks(UUID documentId, List<DocumentChunk> chunks) {
    // El índice léxico de PostgreSQL es una columna generada de rag_chunks:
    // no hay nada que hacer por fuera de la escritura de la fila.
  }

  /** No-op bajo la Opción B del ADR-025: el ciclo de vida del fragmento lo
   * gobierna {@code VectorStorePort#deleteChunks(UUID)}, que borra la fila y con
   * ella su {@code content_tsv}.
   * @param documentId documento cuyos fragmentos se eliminan */
  @Override
  public void deleteChunks(UUID documentId) {
    // Ídem indexChunks: borrar la fila elimina el artefacto léxico.
  }

  /** Reescribe el idioma de los fragmentos del documento; Postgres vuelve a
   * generar su {@code content_tsv} con la configuración de ese idioma.
   * @param documentId documento cuyos fragmentos se reindexan
   * @param language idioma del índice léxico */
  @Override
  public void setLanguage(UUID documentId, LexicalLanguage language) {
    if (documentId == null || language == null) {
      return;
    }
    jdbc.update("update llm.rag_chunks set lexical_language = ? where document_id = ?"
        + " and lexical_language <> ?", language.code(), documentId, language.code());
  }

  /** Los fragmentos sumados después nacen en español; toman el idioma de los
   * que ya tenía el documento, si no era español.
   * @param documentId documento cuyos fragmentos se alinean */
  @Override
  public void alignLanguage(UUID documentId) {
    if (documentId == null) {
      return;
    }
    jdbc.update("update llm.rag_chunks c set lexical_language = o.language from (select"
        + " lexical_language as language from llm.rag_chunks where document_id = ? and"
        + " lexical_language <> 'es' limit 1) o where c.document_id = ?"
        + " and c.lexical_language <> o.language", documentId, documentId);
  }

  /** @param documentId documento cuyos fragmentos se listan
   * @return los fragmentos del documento con su sección, ordenados por índice */
  @Override
  public List<DocumentChunk> getChunks(UUID documentId) {
    return jdbc.query(
        "select c.id, d.course_cohort_id, c.document_id, c.document_name, c.page_number,"
            + " c.chunk_index, c.content, c.section_title, c.page_type, c.image_ref from"
            + " llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id"
            + " where c.document_id = ? order by c.chunk_index asc",
        (rs, row) -> mapChunk(rs, 0.0),
        documentId);
  }

  /** @param courseCohortId cohorte propietaria
   * @param documentIds documentos autorizados
   * @param query texto de la consulta
   * @param topK cantidad máxima de fragmentos
   * @return los fragmentos con mayor ranking, con el score normalizado */
  @Override
  public List<DocumentChunk> searchTopK(
      UUID courseCohortId, List<UUID> documentIds, String query, int topK) {
    if (courseCohortId == null
        || documentIds == null
        || documentIds.isEmpty()
        || query == null
        || query.isBlank()
        || topK <= 0) {
      return Collections.emptyList();
    }

    return rankedSearch(
        "plainto_tsquery", "rank desc", query, courseCohortId, documentIds, topK);
  }

  /** {@inheritDoc} */
  @Override
  public List<DocumentChunk> searchAnyTermTopK(
      UUID courseCohortId, List<UUID> documentIds, String query, int topK) {
    // Igual que searchTopK, pero con OR entre los términos: con un enunciado
    // largo, exigir todas las palabras casi nunca encuentra nada.
    String terms = AnyTermQuery.of(query);
    if (courseCohortId == null
        || documentIds == null
        || documentIds.isEmpty()
        || terms.isEmpty()
        || topK <= 0) {
      return Collections.emptyList();
    }
    // Los términos ya vienen saneados (solo letras y dígitos unidos con |):
    // to_tsquery no puede fallar por la sintaxis del enunciado.
    return rankedSearch("to_tsquery", "rank desc, c.document_id, c.chunk_index",
        terms, courseCohortId, documentIds, topK);
  }

  /** {@inheritDoc} */
  @Override
  public List<String> chunkTexts(UUID courseCohortId, UUID documentId, int limit) {
    if (courseCohortId == null || documentId == null || limit <= 0) {
      return Collections.emptyList();
    }
    // Mismo aislamiento que la búsqueda: solo un documento activo de la cohorte.
    return jdbc.queryForList(
        "select c.content from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id"
            + " and d.active = true and d.course_cohort_id = ? where c.document_id = ?"
            + " order by c.chunk_index limit ?",
        String.class, courseCohortId, documentId, limit);
  }

  // Consulta común a las dos búsquedas: cambian la función que arma el tsquery
  // y el orden. Ambos llegan como constantes de esta clase, nunca del usuario;
  // los valores van siempre como parámetros.
  // El rank de ts_rank_cd no está acotado; se normaliza UNA sola vez a [0,1)
  // en el dominio (LexicalScoreNormalizer). No usar el flag `32` de Postgres:
  // ya aplica x/(x+1) y duplicaría la normalización (capando el score en 0,5).
  private List<DocumentChunk> rankedSearch(String tsQueryFunction, String orderBy,
      String query, UUID courseCohortId, List<UUID> documentIds, int topK) {
    // Registro 2026-11-17: con el interruptor, cada idioma se compara con su
    // propia configuración. Va como constante en cada rama del OR para que
    // Postgres use el GIN (rag_chunks_tsv_idx); una configuración leída de la
    // fila lo impide. Apagado, es la consulta de siempre, en español.
    List<Object> params = new ArrayList<>();
    String match;
    String rankQuery;
    if (byLanguage) {
      List<String> branches = new ArrayList<>();
      StringBuilder rankCase = new StringBuilder(RANK_CASE_INITIAL_CAPACITY).append("case c.lexical_language");
      for (LexicalLanguage language : LexicalLanguage.values()) {
        String config = tsQueryFunction + "('" + language.textSearchConfig() + "', ?)";
        branches.add("(c.lexical_language = '" + language.code() + "' and c.content_tsv @@ "
            + config + ")");
        rankCase.append(" when '").append(language.code()).append("' then ").append(config);
        params.add(query);
      }
      rankQuery = rankCase.append(" end").toString();
      match = "(" + String.join(" or ", branches) + ")";
    } else {
      rankQuery = tsQueryFunction + "(" + SPANISH + ", ?)";
      match = "c.content_tsv @@ " + rankQuery;
      params.add(query);
    }
    String inSql = String.join(",", Collections.nCopies(documentIds.size(), "?"));
    String sql =
        "select c.id, d.course_cohort_id, c.document_id, c.document_name, c.page_number,"
            + " c.chunk_index, c.content, c.section_title, c.page_type, c.image_ref,"
            + " ts_rank_cd(c.content_tsv, " + rankQuery + ") as rank from"
            + " llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id and"
            + " d.active = true and d.course_cohort_id = ? where c.document_id in ("
            + inSql
            + ") and " + match + availability.andOpen()
            + " order by " + orderBy + " limit ?";

    params.add(courseCohortId);
    params.addAll(documentIds);
    if (byLanguage) {
      params.addAll(Collections.nCopies(LexicalLanguage.values().length, query));
    } else {
      params.add(query);
    }
    params.add(topK);

    return jdbc.query(
        sql,
        (rs, row) -> mapChunk(rs, LexicalScoreNormalizer.normalize(rs.getDouble("rank"))),
        params.toArray());
  }

  private static DocumentChunk mapChunk(java.sql.ResultSet rs, double score)
      throws java.sql.SQLException {
    return DocumentChunk.of(
        new DocumentChunk.Identity(
            rs.getObject("id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("document_id", UUID.class)),
        new DocumentChunk.Location(
            rs.getString("document_name"),
            rs.getInt("page_number"),
            rs.getInt("chunk_index"),
            rs.getString("section_title")),
        new DocumentChunk.Content(
            rs.getString("content"),
            score,
            rs.getString("page_type"),
            rs.getString("image_ref")));
  }
}
