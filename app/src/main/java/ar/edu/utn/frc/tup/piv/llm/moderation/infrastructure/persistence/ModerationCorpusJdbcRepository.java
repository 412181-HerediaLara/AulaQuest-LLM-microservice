package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusAuditEntry;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCategoryCount;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusFilter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusOverlap;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusSuggestion;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Corpus de moderación editable sobre JDBC (MOD-H09). El texto de los
 * mensajes vive solo en la base: nunca se escribe en logs. */
@Repository
public class ModerationCorpusJdbcRepository implements ModerationCorpusPort {

  /** Candado de aplicación que serializa las escrituras del corpus. */
  private static final String LOCK_KEY = "moderation_corpus";

  /** Nombre de la columna y del campo de la categoría. */
  private static final String COL_CATEGORY = "category";

  /** Largo del comienzo del mensaje que se muestra como sugerencia. */
  private static final int SNIPPET_LENGTH = 120;

  /** Capacidad inicial del filtro dinámico del listado. */
  private static final int WHERE_CAPACITY = 128;

  /** Columnas de un caso, en el orden que lee {@link #toCase}. */
  private static final String COLUMNS = """
      id, case_ref, dataset, candidate, context::text as context, category,
      expected_severity, expected_block, doubtful, notes, second_annotation
      """;

  /** Consulta base de un caso, sin filtros. */
  private static final String SELECT_CASES =
      "select " + COLUMNS + " from llm.moderation_corpus_cases";

  /** Acceso a la base. */
  private final JdbcTemplate jdbc;

  /** Lectura y escritura del contexto y de la auditoría. */
  private final ObjectMapper mapper;

  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam acceso a la base
   * @param mapperParam lector y escritor de JSON
   * @param organizationsParam organización del pedido */
  public ModerationCorpusJdbcRepository(JdbcTemplate jdbcParam,
      ObjectMapper mapperParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.organizations = organizationsParam;
  }

  /** Toma el candado de escritura. No pensado para extensión.
   * @return la versión que producirá el cambio */
  @Override
  public int lockForWrite() {
    jdbc.queryForList("select pg_advisory_xact_lock(hashtext(?))",
        LOCK_KEY + ":" + organizations.organizationForWrite());
    return currentVersion() + 1;
  }

  /** Versión vigente del corpus. No pensado para extensión.
   * @return la versión vigente (1 es la semilla) */
  @Override
  public int currentVersion() {
    Integer version = jdbc.queryForObject(
        "select coalesce(max(corpus_version), 1) from llm.moderation_corpus_audit"
            + " where organization_id = ?",
        Integer.class, organizations.organizationFilter());
    return version == null ? 1 : version;
  }

  /** Lista casos con filtros y paginación. No pensado para extensión.
   * @param filter filtros del listado
   * @param page número de página, desde 0
   * @param size casos por página
   * @return la página pedida */
  @Override
  public CorpusPage list(CorpusFilter filter, int page, int size) {
    StringBuilder where = new StringBuilder(WHERE_CAPACITY).append(" where organization_id = ?");
    List<Object> args = new ArrayList<>();
    args.add(organizations.organizationFilter());
    if (filter.dataset() != null) {
      where.append(" and dataset = ?");
      args.add(filter.dataset().name());
    }
    if (filter.category() != null) {
      where.append(" and category = ?");
      args.add(filter.category());
    }
    if (filter.severity() != null) {
      where.append(" and expected_severity = ?");
      args.add(filter.severity().name());
    }
    Long total = jdbc.queryForObject(
        "select count(*) from llm.moderation_corpus_cases" + where,
        Long.class, args.toArray());
    args.add(size);
    args.add((long) page * size);
    List<CorpusCase> items = jdbc.query(
        SELECT_CASES + where
            + " order by dataset, case_ref limit ? offset ?",
        (rs, row) -> toCase(rs), args.toArray());
    return new CorpusPage(items, total == null ? 0 : total);
  }

  /** Busca un caso por id. No pensado para extensión.
   * @param id identificador del caso
   * @return el caso, si existe */
  @Override
  public Optional<CorpusCase> find(UUID id) {
    return jdbc.query(SELECT_CASES + " where id = ? and organization_id = ?",
        (rs, row) -> toCase(rs), id, organizations.organizationFilter()).stream().findFirst();
  }

  /** Todos los casos del golden set. No pensado para extensión.
   * @return los casos del golden set */
  @Override
  public List<CorpusCase> golden() {
    return jdbc.query(SELECT_CASES + " where organization_id = ? and dataset = 'GOLDEN'"
        + " order by case_ref", (rs, row) -> toCase(rs), organizations.organizationFilter());
  }

  /** Cuenta los casos de una categoría. No pensado para extensión.
   * @param dataset set a contar
   * @param category categoría a contar
   * @return cantidad de casos */
  @Override
  public long countByCategory(CorpusDataset dataset, String category) {
    Long count = jdbc.queryForObject(
        "select count(*) from llm.moderation_corpus_cases"
            + " where organization_id = ? and dataset = ? and category = ?",
        Long.class, organizations.organizationFilter(), dataset.name(), category);
    return count == null ? 0 : count;
  }

  /** Próxima referencia libre. No pensado para extensión.
   * @return la referencia, por ejemplo c-061 */
  @Override
  public String nextCalibrationRef() {
    Integer next = jdbc.queryForObject(
        "select coalesce(max(substring(case_ref from 3)::int), 0) + 1"
            + " from llm.moderation_corpus_cases"
            + " where organization_id = ? and dataset = 'CALIBRATION' and case_ref ~ '^c-[0-9]+$'",
        Integer.class, organizations.organizationFilter());
    return String.format("c-%03d", next == null ? 1 : next);
  }

  /** Próxima referencia libre del golden. No pensado para extensión.
   * @return la referencia, por ejemplo g-101 */
  @Override
  public String nextGoldenRef() {
    Integer next = jdbc.queryForObject(
        "select coalesce(max(substring(case_ref from 3)::int), 0) + 1"
            + " from llm.moderation_corpus_cases"
            + " where organization_id = ? and dataset = 'GOLDEN' and case_ref ~ '^g-[0-9]+$'",
        Integer.class, organizations.organizationFilter());
    return String.format("g-%03d", next == null ? 1 : next);
  }

  /** Guarda un caso nuevo. No pensado para extensión.
   * @param corpusCase caso sin id
   * @return el caso guardado, con id */
  @Override
  public CorpusCase insert(CorpusCase corpusCase) {
    CorpusCase.Label label = corpusCase.label();
    UUID id = jdbc.queryForObject("""
        insert into llm.moderation_corpus_cases (organization_id, case_ref, dataset, candidate,
          candidate_normalized, context, category, expected_severity,
          expected_block, doubtful, notes, second_annotation)
        values (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)
        returning id
        """, UUID.class, organizations.organizationForWrite(), corpusCase.caseRef(), corpusCase.dataset().name(),
        corpusCase.candidate(), CorpusOverlap.normalize(corpusCase.candidate()),
        contextNode(corpusCase.context()).toString(), label.category(),
        label.severity().name(), label.block(), label.doubtful(),
        label.notes(), nameOrNull(label.secondAnnotation()));
    return find(id).orElseThrow();
  }

  /** Guarda los datos nuevos de un caso. No pensado para extensión.
   * @param corpusCase caso con los datos nuevos
   * @return el caso guardado */
  @Override
  public CorpusCase update(CorpusCase corpusCase) {
    CorpusCase.Label label = corpusCase.label();
    jdbc.update("""
        update llm.moderation_corpus_cases set candidate = ?,
          candidate_normalized = ?, context = ?::jsonb, category = ?,
          expected_severity = ?, expected_block = ?, doubtful = ?, notes = ?,
          updated_at = now()
        where id = ? and organization_id = ?
        """, corpusCase.candidate(),
        CorpusOverlap.normalize(corpusCase.candidate()),
        contextNode(corpusCase.context()).toString(), label.category(),
        label.severity().name(), label.block(), label.doubtful(),
        label.notes(), corpusCase.id(), organizations.organizationFilter());
    return find(corpusCase.id()).orElseThrow();
  }

  /** Borra un caso. No pensado para extensión.
   * @param id caso a borrar */
  @Override
  public void delete(UUID id) {
    jdbc.update("delete from llm.moderation_corpus_cases where id = ? and organization_id = ?", id,
        organizations.organizationFilter());
  }

  /** Deja un cambio en la auditoría. No pensado para extensión.
   * @param entry cambio a registrar */
  @Override
  public void audit(CorpusAuditEntry entry) {
    CorpusCase subject = entry.after() != null ? entry.after() : entry.before();
    jdbc.update("""
        insert into llm.moderation_corpus_audit (organization_id, corpus_version, action,
          case_id, case_ref, dataset, actor, reason, before_data, after_data)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)
        """, organizations.organizationForWrite(), entry.version(), entry.action(), subject.id(), subject.caseRef(),
        subject.dataset().name(), entry.actor(), entry.reason(),
        snapshot(entry.before()), snapshot(entry.after()));
  }

  /** Todos los casos de un set. No pensado para extensión.
   * @param dataset set a exportar
   * @return sus casos, en orden de referencia */
  @Override
  public List<CorpusCase> all(CorpusDataset dataset) {
    return jdbc.query(SELECT_CASES + " where organization_id = ? and dataset = ?"
        + " order by length(case_ref), case_ref",
        (rs, row) -> toCase(rs), organizations.organizationFilter(), dataset.name());
  }

  /** Casos que contienen el texto. No pensado para extensión.
   * @param normalizedQuery texto ya normalizado (sin comodines de LIKE)
   * @param limit cantidad máxima de sugerencias
   * @return casos que contienen el texto, calibración primero */
  @Override
  public List<CorpusSuggestion> suggest(String normalizedQuery, int limit) {
    return jdbc.query("""
        select id, case_ref, dataset, category,
          left(candidate, %d) as snippet
        from llm.moderation_corpus_cases
        where organization_id = ? and candidate_normalized ilike ?
        order by dataset, case_ref limit ?
        """.formatted(SNIPPET_LENGTH),
        (rs, row) -> new CorpusSuggestion(rs.getObject("id", UUID.class),
            rs.getString("case_ref"),
            CorpusDataset.valueOf(rs.getString("dataset")),
            rs.getString(COL_CATEGORY), rs.getString("snippet")),
        organizations.organizationFilter(), "%" + normalizedQuery + "%", limit);
  }

  /** Casos de cada categoría en cada set. No pensado para extensión.
   * @return una fila por categoría con datos */
  @Override
  public List<CorpusCategoryCount> categoryCounts() {
    return jdbc.query("""
        select category,
          count(*) filter (where dataset = 'CALIBRATION') as calibration,
          count(*) filter (where dataset = 'GOLDEN') as golden
        from llm.moderation_corpus_cases where organization_id = ? group by category order by category
        """, (rs, row) -> new CorpusCategoryCount(rs.getString(COL_CATEGORY),
        rs.getLong("calibration"), rs.getLong("golden")), organizations.organizationFilter());
  }

  private CorpusCase toCase(ResultSet rs) throws SQLException {
    return new CorpusCase(rs.getObject("id", UUID.class),
        rs.getString("case_ref"), CorpusDataset.valueOf(rs.getString("dataset")),
        rs.getString("candidate"), contextOf(rs.getString("context")),
        new CorpusCase.Label(rs.getString(COL_CATEGORY),
            ModerationSeverity.valueOf(rs.getString("expected_severity")),
            rs.getBoolean("expected_block"), rs.getBoolean("doubtful"),
            rs.getString("notes"),
            severityOrNull(rs.getString("second_annotation"))));
  }

  private static ModerationSeverity severityOrNull(String name) {
    return name == null ? null : ModerationSeverity.valueOf(name);
  }

  private static String nameOrNull(ModerationSeverity severity) {
    return severity == null ? null : severity.name();
  }

  private List<CorpusContextMessage> contextOf(String json) {
    List<CorpusContextMessage> messages = new ArrayList<>();
    for (JsonNode node : read(json)) {
      messages.add(new CorpusContextMessage(node.get("position").asInt(),
          node.get("sender_id").asText(), node.get("text").asText()));
    }
    return messages;
  }

  private ArrayNode contextNode(List<CorpusContextMessage> context) {
    ArrayNode array = mapper.createArrayNode();
    for (CorpusContextMessage message : context) {
      array.addObject().put("position", message.position())
          .put("sender_id", message.senderId()).put("text", message.text());
    }
    return array;
  }

  private String snapshot(CorpusCase corpusCase) {
    if (corpusCase == null) {
      return null;
    }
    CorpusCase.Label label = corpusCase.label();
    ObjectNode node = mapper.createObjectNode();
    node.put("case_ref", corpusCase.caseRef());
    node.put("dataset", corpusCase.dataset().name());
    node.put("candidate", corpusCase.candidate());
    node.set("context", contextNode(corpusCase.context()));
    node.put(COL_CATEGORY, label.category());
    node.put("expected_severity", label.severity().name());
    node.put("expected_block", label.block());
    node.put("doubtful", label.doubtful());
    node.put("notes", label.notes());
    node.put("second_annotation", nameOrNull(label.secondAnnotation()));
    return node.toString();
  }

  private JsonNode read(String json) {
    try {
      return mapper.readTree(json);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Contexto del corpus ilegible", e);
    }
  }
}
