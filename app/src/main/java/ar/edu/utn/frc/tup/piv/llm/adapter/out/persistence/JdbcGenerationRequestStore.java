package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.TypeDistribution;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC de {@code generation_requests}: guarda los pedidos de generación y es la
 * cola del trabajo. El claim es una sola sentencia con {@code FOR UPDATE SKIP
 * LOCKED}: dos trabajos concurrentes no toman el mismo pedido.
 */
@Repository
@GenerationJobsEnabled
public class JdbcGenerationRequestStore implements GenerationRequestStore {

  /** La última versión del borrador de cada pedido, con sus conteos. */
  private static final String DRAFT_SUMMARIES =
      """
      select d.generation_request_id, d.version, d.status,
        count(*) filter (where q.review_status = 'PENDING') as pending,
        count(*) filter (where q.review_status = 'APPROVED') as approved,
        count(*) filter (where q.review_status = 'DISCARDED') as discarded
      from llm.generation_drafts d
      left join llm.generation_draft_questions q on q.draft_id = d.id
      where d.course_cohort_id = ? and d.generation_request_id = any(?)
        and d.version = (
          select max(v.version) from llm.generation_drafts v
          where v.course_cohort_id = d.course_cohort_id
            and v.generation_request_id = d.generation_request_id)
      group by d.generation_request_id, d.version, d.status
      """;

  /** Columnas de {@code generation_requests} que lee {@link #mapRequest}. */
  private static final String COLUMNS =
      """
      id, course_cohort_id, requested_by, kind, status, total_questions, type_percent::text as type_percent,
      difficulty_percent::text as difficulty_percent,
      distribution::text as distribution, documents::text as documents, focus_topic, instructions,
      seed, request_hash, attempts, failure_code, failure_detail, request_id, traceparent,
      created_at, started_at, finished_at""";
  /** Tabla de pedidos. */
  private static final String TABLE = " from llm.generation_requests ";
  /** Prefijo de los {@code select}. */
  private static final String SELECT = "select ";
  /** Filtro del pedido de un docente en un curso-cohorte. */
  private static final String OWNED = "where course_cohort_id = ? and requested_by = ? ";
  /** Prefijo de las transiciones: solo un pedido en generación puede cambiar. */
  private static final String UPDATE = "update llm.generation_requests set ";
  /** Condición común de las transiciones: sigue en generación y es el mismo intento. */
  private static final String WHILE_GENERATING =
      " where id = ? and status = 'GENERATING' and attempts = ?";
  /** Máximo de pedidos que devuelve el listado. */
  private static final int LIST_LIMIT = 100;
  /** Milisegundos por segundo, para pasar una duración a segundos con decimales. */
  private static final double MILLIS_PER_SECOND = 1000.0;

  /**
   * Porcentajes por tipo con las claves como texto: las filas viejas tienen los
   * nombres anteriores al renombre.
   */
  private static final TypeReference<Map<String, Integer>> TYPE_PERCENT = new TypeReference<>() { };
  /** Tipo del mapa de porcentajes por dificultad. */
  private static final TypeReference<Map<Difficulty, Integer>> DIFFICULTY_PERCENT = new TypeReference<>() { };
  /** Tipo de la distribución guardada. */
  private static final TypeReference<List<TypeDistribution>> DISTRIBUTION = new TypeReference<>() { };
  /** Tipo de la lista de documentos guardada. */
  private static final TypeReference<List<StoredRange>> DOCUMENTS = new TypeReference<>() { };

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Serializa y lee las columnas JSON. */
  private final ObjectMapper mapper;
  /** Mapea una fila a un pedido. */
  private final RowMapper<GenerationRequest> requests = (rs, n) -> mapRequest(rs);
  /** Mapea una fila a un pedido ya guardado, con su huella. */
  private final RowMapper<Saved> saved =
      (rs, n) -> new Saved(mapRequest(rs), rs.getString("request_hash"), false);

  /**
   * Crea el repositorio.
   *
   * @param jdbcParam acceso JDBC
   * @param mapperParam serializador JSON
   */
  public JdbcGenerationRequestStore(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
  }

  /** {@inheritDoc}. */
  @Override
  public Saved saveIfAbsent(NewRequest request) {
    GenerationSpec spec = request.spec();
    List<UUID> inserted =
        jdbc.query(
            """
            insert into llm.generation_requests (course_cohort_id, requested_by, kind, total_questions,
              type_percent, difficulty_percent, distribution, documents, focus_topic, instructions, seed,
              idempotency_key, request_hash, request_id, traceparent)
            values (?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), cast(? as jsonb), cast(? as jsonb), ?, ?, ?, ?, ?, ?, ?)
            on conflict on constraint generation_requests_idempotency_uk do nothing
            returning id
            """,
            (rs, n) -> rs.getObject("id", UUID.class),
            request.courseCohortId(),
            request.requestedBy(),
            spec.kind().name(),
            spec.plan().total(),
            write(spec.plan().typePercent()),
            write(spec.plan().difficultyPercent()),
            spec.plan().distribution().isEmpty() ? null : write(spec.plan().distribution()),
            write(spec.scope().documents().stream().map(StoredRange::of).toList()),
            spec.scope().focusTopic(),
            spec.instructions(),
            spec.seed(),
            request.idempotencyKey(),
            request.requestHash(),
            request.trace().requestId(),
            request.trace().traceparent());
    Saved stored =
        findByKey(request.courseCohortId(), request.requestedBy(), request.idempotencyKey())
            .orElseThrow(() -> new IllegalStateException("El pedido guardado no se encontró"));
    return new Saved(stored.request(), stored.requestHash(), !inserted.isEmpty());
  }

  /** {@inheritDoc}. */
  @Override
  public void lockOwner(UUID courseCohortId, UUID requestedBy) {
    jdbc.query(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))",
        (RowCallbackHandler) rs -> { },
        courseCohortId + ":" + requestedBy);
  }

  /** {@inheritDoc}. */
  @Override
  public int countSince(UUID courseCohortId, UUID requestedBy, Instant since) {
    Integer count =
        jdbc.queryForObject(
            "select count(*)" + TABLE + OWNED + "and created_at >= ?",
            Integer.class,
            courseCohortId,
            requestedBy,
            Timestamp.from(since));
    return count == null ? 0 : count;
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<Saved> findByKey(UUID courseCohortId, UUID requestedBy, UUID idempotencyKey) {
    return jdbc
        .query(
            SELECT + COLUMNS + TABLE + OWNED + "and idempotency_key = ?",
            saved,
            courseCohortId,
            requestedBy,
            idempotencyKey)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<GenerationRequest> find(UUID courseCohortId, UUID requestedBy, UUID id) {
    return jdbc
        .query(SELECT + COLUMNS + TABLE + OWNED + "and id = ?", requests, courseCohortId, requestedBy, id)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public List<GenerationRequest> list(UUID courseCohortId, UUID requestedBy) {
    return jdbc.query(
        SELECT + COLUMNS + TABLE + OWNED + "order by created_at desc limit " + LIST_LIMIT,
        requests,
        courseCohortId,
        requestedBy);
  }

  /** {@inheritDoc}. */
  @Override
  public Map<UUID, DraftSummary> draftSummaries(
      UUID courseCohortId, Collection<UUID> requestIds) {
    if (requestIds.isEmpty()) {
      return Map.of();
    }
    Map<UUID, DraftSummary> summaries = new HashMap<>();
    jdbc.query(
        connection -> {
          var statement = connection.prepareStatement(DRAFT_SUMMARIES);
          statement.setObject(1, courseCohortId);
          statement.setArray(2, connection.createArrayOf("uuid", requestIds.toArray()));
          return statement;
        },
        (RowCallbackHandler)
            rs ->
                summaries.put(
                    rs.getObject("generation_request_id", UUID.class),
                    new DraftSummary(
                        rs.getInt("version"),
                        DraftStatus.valueOf(rs.getString("status")),
                        rs.getInt("pending"),
                        rs.getInt("approved"),
                        rs.getInt("discarded"))));
    return summaries;
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<GenerationRequest> claimNext(Duration maxRunning) {
    return jdbc
        .query(
            UPDATE
                + """
                status = 'GENERATING', started_at = now(), attempts = attempts + 1
                where id = (
                  select id from llm.generation_requests
                  where (status = 'PENDING' and next_attempt_at <= now())
                     or (status = 'GENERATING' and started_at < now() - make_interval(secs => ?))
                  order by created_at for update skip locked limit 1)
                returning\s"""
                + COLUMNS,
            requests,
            maxRunning.toMillis() / MILLIS_PER_SECOND)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc}. */
  @Override
  public boolean markReady(UUID id, int attempt) {
    return jdbc.update(
            UPDATE
                + "status = 'READY', finished_at = now(), failure_code = null, failure_detail = null"
                + WHILE_GENERATING,
            id,
            attempt)
        == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public boolean retryLater(UUID id, int attempt, Duration delay, String code) {
    return jdbc.update(
            UPDATE
                + "status = 'PENDING', started_at = null, failure_code = ?,"
                + " next_attempt_at = now() + make_interval(secs => ?)"
                + WHILE_GENERATING,
            code,
            delay.toMillis() / MILLIS_PER_SECOND,
            id,
            attempt)
        == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public boolean fail(UUID id, int attempt, String code, String detail) {
    return jdbc.update(
            UPDATE
                + "status = 'FAILED', finished_at = now(), failure_code = ?, failure_detail = ?"
                + WHILE_GENERATING,
            code,
            detail,
            id,
            attempt)
        == 1;
  }

  // Las claves viejas (SINGLE_WORD, ESSAY) se traducen al leerlas.
  private static Map<QuestionType, Integer> percentsByType(Map<String, Integer> stored) {
    Map<QuestionType, Integer> percents = new EnumMap<>(QuestionType.class);
    stored.forEach((key, value) -> percents.put(QuestionType.fromStored(key), value));
    return percents;
  }

  private List<TypeDistribution> distributionOf(String json) {
    return json == null ? List.of() : read(json, DISTRIBUTION);
  }

  private GenerationRequest mapRequest(ResultSet rs) throws SQLException {
    var plan =
        new PlanRequest(
            rs.getInt("total_questions"),
            percentsByType(read(rs.getString("type_percent"), TYPE_PERCENT)),
            read(rs.getString("difficulty_percent"), DIFFICULTY_PERCENT),
            distributionOf(rs.getString("distribution")));
    List<DocumentRange> documents =
        read(rs.getString("documents"), DOCUMENTS).stream().map(StoredRange::toRange).toList();
    var scope = new MaterialScope(documents, rs.getString("focus_topic"));
    var spec =
        new GenerationSpec(
            GenerationKind.valueOf(rs.getString("kind")),
            plan,
            scope,
            rs.getString("instructions"),
            rs.getLong("seed"));
    String failureCode = rs.getString("failure_code");
    var failure =
        failureCode == null
            ? null
            : new GenerationRequest.Failure(failureCode, rs.getString("failure_detail"));
    var state =
        new GenerationRequest.State(
            GenerationStatus.valueOf(rs.getString("status")),
            rs.getInt("attempts"),
            failure,
            instant(rs, "created_at"),
            instant(rs, "started_at"),
            instant(rs, "finished_at"));
    return new GenerationRequest(
        rs.getObject("id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("requested_by", UUID.class),
        spec,
        state,
        new GenerationRequest.Trace(rs.getString("request_id"), rs.getString("traceparent")));
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }

  private String write(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo serializar el pedido de generación", e);
    }
  }

  private <T> T read(String json, TypeReference<T> type) {
    try {
      return mapper.readValue(json, type);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Pedido de generación ilegible", e);
    }
  }

  /**
   * Documento en la columna JSONB, con claves snake_case como las columnas.
   * @param documentId documento del curso
   * @param pageFrom primera página, o null
   * @param pageTo última página, o null
   */
  private record StoredRange(
      @JsonProperty("document_id") UUID documentId,
      @JsonProperty("page_from") Integer pageFrom,
      @JsonProperty("page_to") Integer pageTo) {

    static StoredRange of(DocumentRange range) {
      return new StoredRange(range.documentId(), range.pageFrom(), range.pageTo());
    }

    DocumentRange toRange() {
      return new DocumentRange(documentId, pageFrom, pageTo);
    }
  }
}
