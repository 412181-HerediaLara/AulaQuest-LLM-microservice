package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.SummaryPlanJson;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Cola de los PDF del cuaderno (V330): {@code SKIP LOCKED}. Mientras se
 * genera, la fuente queda en {@code QUEUED} con
 * {@code next_attempt_at = infinity} para que la cola de lectura no la tome; al
 * terminar, el PDF se guarda para descargarlo y se deja como subida para que
 * esa cola lo lea. */
@Repository
public class JdbcNotebookPdfJobs implements NotebookPdfJobPort {
  /** Tipo de archivo del PDF. */
  static final String PDF_MEDIA_TYPE = "application/pdf";
  /** Columnas de un trabajo reclamado. */
  private static final String JOB_COLUMNS = "id, source_id, organization_id, course_cohort_id, learner_id,"
      + " message_id, conversation_id, plan_snapshot::text as plan, config::text as config,"
      + " selection::text as selection, lane, charge::text as charge, attempts, claim_token, request_id, traceparent";
  /** Filtro de la fuente del dueño. */
  private static final String SOURCE_OWNER = " s.organization_id = ? and s.course_cohort_id = ? and s.learner_id = ?";
  /** JSON del trabajo. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookPdfJobs(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> sourceByKey(UUID courseCohortId, UUID learnerId, UUID key) {
    return jdbc.query("select source_id from llm.notebook_pdf_jobs where organization_id = ?"
        + " and course_cohort_id = ? and learner_id = ? and idempotency_key = ?",
        (rs, n) -> rs.getObject(1, UUID.class), organizations.organizationFilter(), courseCohortId, learnerId, key)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasActive(UUID courseCohortId, UUID learnerId) {
    Integer total = jdbc.queryForObject("select count(*) from llm.notebook_pdf_jobs where organization_id = ?"
        + " and course_cohort_id = ? and learner_id = ? and state in ('QUEUED', 'RUNNING')", Integer.class,
        organizations.organizationFilter(), courseCohortId, learnerId);
    return total != null && total > 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void insert(NewJob job) {
    var frozen = job.frozen();
    jdbc.update("insert into llm.notebook_pdf_jobs (source_id, organization_id, course_cohort_id, learner_id,"
        + " message_id, conversation_id, plan_snapshot, config, selection, lane, charge, idempotency_key,"
        + " request_id, traceparent) values (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?::jsonb, ?, ?, ?)",
        job.sourceId(), organizations.organizationForWrite(), job.courseCohortId(), job.learnerId(),
        frozen.messageId(), frozen.conversationId(), SummaryPlanJson.write(frozen.plan()), config(frozen.config()),
        selection(frozen.selection()), job.lane().name(), charge(job.charge()), job.key(),
        job.trace().requestId(), job.trace().traceparent());
    jdbc.update("update llm.notebook_sources set next_attempt_at = 'infinity', media_type = ?, updated_at = now()"
        + " where id = ?", PDF_MEDIA_TYPE, job.sourceId());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Optional<Job> claimNext(Duration lease) {
    UUID token = UUID.randomUUID();
    return jdbc.query("update llm.notebook_pdf_jobs set state = 'RUNNING', claim_token = ?,"
        + " claimed_until = now() + make_interval(secs => ?), attempts = attempts + 1, updated_at = now()"
        + " where id = (select id from llm.notebook_pdf_jobs where (state = 'QUEUED' and next_attempt_at <= now())"
        + " or (state = 'RUNNING' and claimed_until < now() and attempts < ?) order by next_attempt_at, id"
        + " for update skip locked limit 1) returning " + JOB_COLUMNS,
        (rs, n) -> job(rs), token, lease.toSeconds(), MAX_ATTEMPTS).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<Job> exhausted() {
    return jdbc.query("select " + JOB_COLUMNS + " from llm.notebook_pdf_jobs where state = 'RUNNING'"
        + " and claimed_until < now() and attempts >= ?", (rs, n) -> job(rs), MAX_ATTEMPTS);
  }

  /** {@inheritDoc} */
  @Override
  public boolean extend(UUID id, UUID token, Duration lease) {
    return jdbc.update("update llm.notebook_pdf_jobs set claimed_until = now() + make_interval(secs => ?)"
        + " where id = ? and claim_token = ? and state = 'RUNNING'", lease.toSeconds(), id, token) > 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean complete(Job job, byte[] bytes, int pages) {
    var owned = jdbc.query("select j.id from llm.notebook_pdf_jobs j join llm.notebook_sources s"
        + " on s.id = j.source_id where j.id = ? and j.claim_token = ? and j.state = 'RUNNING' for update",
        (rs, n) -> rs.getObject(1, UUID.class), job.id(), job.token());
    if (owned.isEmpty()) {
      return false;
    }
    jdbc.update("insert into llm.notebook_source_files (source_id, media_type, bytes, size_bytes, page_count)"
        + " values (?, ?, ?, ?, ?) on conflict (source_id) do update set bytes = excluded.bytes,"
        + " size_bytes = excluded.size_bytes, page_count = excluded.page_count",
        job.sourceId(), PDF_MEDIA_TYPE, bytes, (long) bytes.length, pages);
    jdbc.update("insert into llm.notebook_source_uploads (source_id, bytes) values (?, ?)"
        + " on conflict (source_id) do update set bytes = excluded.bytes", job.sourceId(), bytes);
    jdbc.update("update llm.notebook_sources set state = 'QUEUED', failure_code = null, attempts = 0,"
        + " next_attempt_at = now(), size_bytes = ?, media_type = ?, updated_at = now() where id = ?",
        (long) bytes.length, PDF_MEDIA_TYPE, job.sourceId());
    jdbc.update("update llm.notebook_pdf_jobs set state = 'DONE', claim_token = null, claimed_until = null,"
        + " failure_code = null, updated_at = now() where id = ?", job.id());
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public boolean retryLater(UUID id, UUID token, Duration backoff) {
    return jdbc.update("update llm.notebook_pdf_jobs set state = 'QUEUED', claim_token = null,"
        + " claimed_until = null, next_attempt_at = now() + make_interval(secs => ?), updated_at = now()"
        + " where id = ? and claim_token = ? and state = 'RUNNING'", backoff.toSeconds(), id, token) > 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean fail(Job job, String code, Runnable refund) {
    boolean updated = jdbc.update("update llm.notebook_pdf_jobs set state = 'FAILED', failure_code = ?,"
        + " claim_token = null, claimed_until = null, updated_at = now()"
        + " where id = ? and claim_token = ? and state = 'RUNNING'", code, job.id(), job.token()) > 0;
    if (updated) {
      jdbc.update("update llm.notebook_sources set state = 'FAILED', failure_code = ?, next_attempt_at = now(),"
          + " updated_at = now() where id = ? and state <> 'READY'", code, job.sourceId());
      // En la misma transacción: si no se puede devolver, el trabajo no queda
      // fallido y la próxima vuelta lo vuelve a intentar.
      refund.run();
    }
    return updated;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean requeue(UUID sourceId, UUID courseCohortId, UUID learnerId, Charge charge) {
    boolean updated = jdbc.update("update llm.notebook_pdf_jobs set state = 'QUEUED', attempts = 0,"
        + " next_attempt_at = now(), failure_code = null, charge = ?::jsonb, updated_at = now()"
        + " where source_id = ? and organization_id = ? and course_cohort_id = ? and learner_id = ?"
        + " and state = 'FAILED'", charge(charge), sourceId, organizations.organizationFilter(), courseCohortId,
        learnerId) > 0;
    if (updated) {
      jdbc.update("update llm.notebook_sources set state = 'QUEUED', failure_code = null,"
          + " next_attempt_at = 'infinity', updated_at = now() where id = ?", sourceId);
    }
    return updated;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Failed> failed(UUID sourceId, UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select lane, (config ->> 'pages')::int from llm.notebook_pdf_jobs where source_id = ?"
        + " and organization_id = ? and course_cohort_id = ? and learner_id = ? and state = 'FAILED'",
        (rs, n) -> new Failed(Lane.valueOf(rs.getString(1)), rs.getInt(2)),
        sourceId, organizations.organizationFilter(), courseCohortId, learnerId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<StoredFile> file(UUID sourceId, UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select s.name, f.bytes, f.page_count from llm.notebook_source_files f"
        + " join llm.notebook_sources s on s.id = f.source_id where f.source_id = ? and" + SOURCE_OWNER,
        (rs, n) -> new StoredFile(rs.getString("name"), rs.getBytes("bytes"), rs.getInt("page_count")),
        sourceId, organizations.organizationFilter(), courseCohortId, learnerId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, Integer> pages(UUID courseCohortId, UUID learnerId, List<UUID> sourceIds) {
    Map<UUID, Integer> pages = new HashMap<>();
    if (sourceIds.isEmpty()) {
      return pages;
    }
    List<Object> args = new ArrayList<>(List.of(organizations.organizationFilter(), courseCohortId, learnerId));
    args.addAll(sourceIds);
    jdbc.query("select f.source_id, f.page_count from llm.notebook_source_files f join llm.notebook_sources s"
        + " on s.id = f.source_id where" + SOURCE_OWNER + " and f.source_id in ("
        + String.join(", ", java.util.Collections.nCopies(sourceIds.size(), "?")) + ")",
        rs -> {
          pages.put(rs.getObject(1, UUID.class), rs.getInt(2));
        }, args.toArray());
    return pages;
  }

  // Un trabajo que ya no se puede leer (un catálogo que cambió) vuelve sin lo
  // congelado: el worker lo deja fallido en vez de trabar la cola.
  private static Job job(ResultSet rs) throws SQLException {
    return new Job(rs.getObject("id", UUID.class), rs.getObject("source_id", UUID.class),
        rs.getObject("organization_id", UUID.class), rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("learner_id", UUID.class), frozenOrNull(rs), Lane.valueOf(rs.getString("lane")),
        chargeOrNull(rs.getString("charge")), rs.getObject("claim_token", UUID.class), rs.getInt("attempts"),
        new NotebookSourcePort.Trace(rs.getString("request_id"), rs.getString("traceparent")));
  }

  private static Frozen frozenOrNull(ResultSet rs) throws SQLException {
    var plan = SummaryPlanJson.read(rs.getString("plan"));
    if (plan.isEmpty()) {
      return null;
    }
    try {
      return new Frozen(rs.getObject("message_id", UUID.class), rs.getObject("conversation_id", UUID.class),
          plan.get(), config(tree(rs.getString("config"))), selection(tree(rs.getString("selection"))));
    } catch (SQLException | IllegalArgumentException unreadable) {
      return null;
    }
  }

  private static Charge chargeOrNull(String json) {
    try {
      return charge(json);
    } catch (SQLException | IllegalArgumentException | DateTimeException unreadable) {
      return null;
    }
  }

  static String config(PdfConfig config) {
    ObjectNode node = MAPPER.createObjectNode();
    node.put("name", config.name());
    node.put("pages", config.pages());
    node.put("page_size", config.pageSize().wire());
    node.put("font_size", config.fontSize().wire());
    node.put("cover", config.cover());
    node.put("toc", config.toc());
    node.put("sources_list", config.sourcesList());
    config.labelIds().forEach(id -> node.withArray("label_ids").add(id.toString()));
    return node.toString();
  }

  static PdfConfig config(JsonNode node) {
    List<UUID> labels = new ArrayList<>();
    node.path("label_ids").forEach(id -> labels.add(UUID.fromString(id.asText())));
    return new PdfConfig(node.path("name").asText(), node.path("pages").asInt(1),
        PdfConfig.PageSize.of(node.path("page_size").asText()).orElse(PdfConfig.PageSize.A4),
        PdfConfig.FontSize.of(node.path("font_size").asText()).orElse(PdfConfig.FontSize.NORMAL),
        node.path("cover").asBoolean(true), node.path("toc").asBoolean(true),
        node.path("sources_list").asBoolean(true), labels);
  }

  private static String selection(Selection selection) {
    ObjectNode node = MAPPER.createObjectNode();
    selection.courseDocuments().forEach(id -> node.withArray("course_documents").add(id.toString()));
    selection.ownSources().forEach(id -> node.withArray("own_sources").add(id.toString()));
    return node.toString();
  }

  private static Selection selection(JsonNode node) {
    Set<UUID> course = new HashSet<>();
    Set<UUID> own = new HashSet<>();
    node.path("course_documents").forEach(id -> course.add(UUID.fromString(id.asText())));
    node.path("own_sources").forEach(id -> own.add(UUID.fromString(id.asText())));
    return new Selection(course, own);
  }

  private static String charge(Charge charge) {
    if (charge == null) {
      return null;
    }
    ObjectNode node = MAPPER.createObjectNode();
    node.put("period", charge.period());
    node.put("period_start", charge.periodStart().toString());
    node.put("count", charge.count());
    return node.toString();
  }

  private static Charge charge(String json) throws SQLException {
    if (json == null) {
      return null;
    }
    JsonNode node = tree(json);
    return new Charge(node.path("period").asText(), LocalDate.parse(node.path("period_start").asText()),
        node.path("count").asInt());
  }

  private static JsonNode tree(String json) throws SQLException {
    try {
      return MAPPER.readTree(json);
    } catch (JsonProcessingException invalid) {
      throw new SQLException("JSON del trabajo ilegible", invalid);
    }
  }
}
