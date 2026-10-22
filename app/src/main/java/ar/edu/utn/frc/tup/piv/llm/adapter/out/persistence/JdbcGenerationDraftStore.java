package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationDraftStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ReviewEvent;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ModelUsage;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Persistencia JDBC para borradores, preguntas y eventos de revisión.
 */
@Repository
@GenerationJobsEnabled
public class JdbcGenerationDraftStore implements GenerationDraftStore {

  /** Columnas de la tabla generation_drafts. */
  private static final String DRAFT_COLUMNS =
      """
      id, generation_request_id, course_cohort_id, version, status,
      based_on_version, created_by, prompt_version, provider, model,
      input_tokens, output_tokens, model_calls, approved_by, approved_at,
      approved_count, discarded_count, created_at
      """;

  /** Columnas de la tabla generation_draft_questions. */
  private static final String QUESTION_COLUMNS =
      """
      id, draft_id, course_cohort_id, position, question_type, difficulty,
      statement, answer::text as answer_json, review_status, edited,
      regenerations_used, failure_reasons::text as failure_reasons_json,
      source_fragment_id, source_document_id, source_document_name,
      source_page_number, source_chunk_index, source_text, updated_at
      """;

  /** Prefijo común de consultas select. */
  private static final String SELECT = "select ";
  /** Cláusula from para la tabla de borradores. */
  private static final String FROM_DRAFTS = " from llm.generation_drafts ";
  /** Clave JSON para la respuesta correcta. */
  private static final String CORRECT_ANSWER = "correct_answer";
  /** Pares de emparejar en el JSON de la respuesta. */
  private static final String PAIRS = "pairs";
  /** Elemento izquierdo de un par. */
  private static final String LEFT = "left";
  /** Elemento derecho de un par. */
  private static final String RIGHT = "right";
  /** Elementos de ordenar, en el orden correcto. */
  private static final String ORDERED_ITEMS = "ordered_items";
  /** Texto de completar, con un marcador por hueco. */
  private static final String TEXT = "text";
  /** Huecos de completar. */
  private static final String GAPS = "gaps";
  /** Opciones de un hueco. */
  private static final String OPTIONS = "options";
  /** Opción correcta de un hueco. */
  private static final String CORRECT_INDEX = "correct_index";
  /** Referencia de tipo para deserializar listas de strings. */
  private static final TypeReference<List<String>> STRING_LIST =
      new TypeReference<>() { };

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Serializador JSON para respuestas y motivos. */
  private final ObjectMapper mapper;

  /**
   * Crea el adaptador JDBC del almacén de borradores.
   *
   * @param jdbcParam plantilla JDBC
   * @param mapperParam serializador Jackson
   */
  public JdbcGenerationDraftStore(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
  }

  /** {@inheritDoc}. */
  @Override
  public ReviewDraft saveInitialDraftIfAbsent(ReviewDraft draft) {
    UUID draftId = draft.id();
    ModelUsage usage = draft.usage();
    jdbc.update(
        """
        insert into llm.generation_drafts (
          id, generation_request_id, course_cohort_id, version, status,
          based_on_version, created_by, prompt_version, provider, model,
          input_tokens, output_tokens, model_calls, created_at
        ) values (
          ?, ?, ?, 1, 'IN_REVIEW',
          null, ?, ?, ?, ?,
          ?, ?, ?, ?
        )
        on conflict (generation_request_id, version) do nothing
        """,
        draftId,
        draft.generationRequestId(),
        draft.courseCohortId(),
        draft.createdBy(),
        usage == null ? null : usage.promptVersion(),
        usage == null ? null : usage.provider(),
        usage == null ? null : usage.model(),
        usage == null ? 0L : usage.inputTokens(),
        usage == null ? 0L : usage.outputTokens(),
        usage == null ? 0 : usage.calls(),
        Timestamp.from(draft.createdAt()));

    // Verificamos si se insertó este borrador o ya existía
    Optional<ReviewDraft> existing =
        findByVersion(draft.courseCohortId(), draft.generationRequestId(), 1);
    if (existing.isPresent() && !existing.get().id().equals(draftId)) {
      return existing.get();
    }

    insertQuestions(draft.courseCohortId(), draftId, draft.questions());
    return findByVersion(draft.courseCohortId(), draft.generationRequestId(), 1).orElse(draft);
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<ReviewDraft> findLatest(UUID courseCohortId, UUID generationRequestId) {
    String sql =
        SELECT
            + DRAFT_COLUMNS
            + FROM_DRAFTS
            + "where course_cohort_id = ? and generation_request_id = ? "
            + "order by version desc limit 1";
    return queryDraft(sql, courseCohortId, generationRequestId);
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<ReviewDraft> findByVersion(
      UUID courseCohortId, UUID generationRequestId, int version) {
    String sql =
        SELECT
            + DRAFT_COLUMNS
            + FROM_DRAFTS
            + "where course_cohort_id = ? and generation_request_id = ? and version = ?";
    return queryDraft(sql, courseCohortId, generationRequestId, version);
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<ReviewDraft> lockForUpdate(UUID courseCohortId, UUID draftId) {
    String sql =
        SELECT
            + DRAFT_COLUMNS
            + FROM_DRAFTS
            + "where course_cohort_id = ? and id = ? for update";
    return queryDraft(sql, courseCohortId, draftId);
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<ReviewDraft> lockLatestForUpdate(
      UUID courseCohortId, UUID generationRequestId) {
    String sql =
        SELECT
            + DRAFT_COLUMNS
            + FROM_DRAFTS
            + "where course_cohort_id = ? and generation_request_id = ? "
            + "order by version desc limit 1 for update";
    return queryDraft(sql, courseCohortId, generationRequestId);
  }

  /** {@inheritDoc}. */
  @Override
  public boolean updateQuestion(
      UUID courseCohortId, UUID draftId, ReviewedQuestion question) {
    int updated =
        jdbc.update(
            """
            update llm.generation_draft_questions set
              statement = ?,
              answer = cast(? as jsonb),
              review_status = ?,
              edited = ?,
              regenerations_used = ?,
              failure_reasons = cast(? as jsonb),
              updated_at = now()
            where course_cohort_id = ? and draft_id = ? and id = ?
            """,
            question.statement(),
            writeAnswer(question.answer()),
            question.reviewStatus().name(),
            question.edited(),
            question.regenerationsUsed(),
            writeFailureReasons(question.failureReasons()),
            courseCohortId,
            draftId,
            question.id());
    return updated == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public boolean markApproved(
      UUID courseCohortId, UUID draftId, DraftApproval approval) {
    int updated =
        jdbc.update(
            """
            update llm.generation_drafts set
              status = 'APPROVED',
              approved_by = ?,
              approved_at = ?,
              approved_count = ?,
              discarded_count = ?
            where course_cohort_id = ? and id = ? and status = 'IN_REVIEW'
            """,
            approval.approvedBy(),
            Timestamp.from(approval.approvedAt()),
            approval.approvedCount(),
            approval.discardedCount(),
            courseCohortId,
            draftId);
    return updated == 1;
  }

  /** {@inheritDoc}. */
  @Override
  public ReviewDraft createNextVersion(ReviewDraft nextVersionDraft) {
    UUID newDraftId = nextVersionDraft.id();
    ModelUsage usage = nextVersionDraft.usage();
    jdbc.update(
        """
        insert into llm.generation_drafts (
          id, generation_request_id, course_cohort_id, version, status,
          based_on_version, created_by, prompt_version, provider, model,
          input_tokens, output_tokens, model_calls, created_at
        ) values (
          ?, ?, ?, ?, 'IN_REVIEW',
          ?, ?, ?, ?, ?,
          ?, ?, ?, ?
        )
        """,
        newDraftId,
        nextVersionDraft.generationRequestId(),
        nextVersionDraft.courseCohortId(),
        nextVersionDraft.version(),
        nextVersionDraft.basedOnVersion(),
        nextVersionDraft.createdBy(),
        usage == null ? null : usage.promptVersion(),
        usage == null ? null : usage.provider(),
        usage == null ? null : usage.model(),
        usage == null ? 0L : usage.inputTokens(),
        usage == null ? 0L : usage.outputTokens(),
        usage == null ? 0 : usage.calls(),
        Timestamp.from(nextVersionDraft.createdAt()));

    insertQuestions(
        nextVersionDraft.courseCohortId(), newDraftId, nextVersionDraft.questions());
    return findByVersion(
            nextVersionDraft.courseCohortId(),
            nextVersionDraft.generationRequestId(),
            nextVersionDraft.version())
        .orElse(nextVersionDraft);
  }

  /** {@inheritDoc}. */
  @Override
  public void recordReviewEvent(ReviewEvent event) {
    jdbc.update(
        """
        insert into llm.generation_review_events (
          id, draft_id, question_id, course_cohort_id, actor_id, action,
          before_state, after_state, request_id, traceparent, created_at
        ) values (
          ?, ?, ?, ?, ?, ?,
          cast(? as jsonb), cast(? as jsonb), ?, ?, ?
        )
        """,
        event.id(),
        event.draftId(),
        event.questionId(),
        event.courseCohortId(),
        event.actorId(),
        event.action().name(),
        event.beforeState(),
        event.afterState(),
        event.requestId(),
        event.traceparent(),
        Timestamp.from(event.createdAt()));
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<GenerationStatus> requestStatus(
      UUID courseCohortId, UUID generationRequestId) {
    String sql =
        "select status from llm.generation_requests where course_cohort_id = ? and id = ?";
    try {
      String status = jdbc.queryForObject(sql, String.class, courseCohortId, generationRequestId);
      return status == null ? Optional.empty() : Optional.of(GenerationStatus.valueOf(status));
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  /** {@inheritDoc}. */
  @Override
  public Optional<RegenerationContext> regenerationContext(
      UUID courseCohortId, UUID generationRequestId) {
    String sql =
        "select focus_topic, instructions from llm.generation_requests "
            + "where course_cohort_id = ? and id = ?";
    List<RegenerationContext> found =
        jdbc.query(
            sql,
            (rs, row) -> new RegenerationContext(rs.getString("focus_topic"), rs.getString("instructions")),
            courseCohortId,
            generationRequestId);
    return found.stream().findFirst();
  }

  private void insertQuestions(
      UUID cohortId, UUID draftId, List<ReviewedQuestion> questions) {
    for (ReviewedQuestion q : questions) {
      SourceFragment src = q.source();
      jdbc.update(
          """
          insert into llm.generation_draft_questions (
            id, draft_id, course_cohort_id, position, question_type, difficulty,
            statement, answer, review_status, edited, regenerations_used,
            failure_reasons, source_fragment_id, source_document_id,
            source_document_name, source_page_number, source_chunk_index,
            source_text, updated_at
          ) values (
            ?, ?, ?, ?, ?, ?,
            ?, cast(? as jsonb), ?, ?, ?,
            cast(? as jsonb), ?, ?,
            ?, ?, ?,
            ?, now()
          )
          """,
          q.id(),
          draftId,
          cohortId,
          q.position(),
          q.type().name(),
          q.difficulty().name(),
          q.statement(),
          writeAnswer(q.answer()),
          q.reviewStatus().name(),
          q.edited(),
          q.regenerationsUsed(),
          writeFailureReasons(q.failureReasons()),
          src.id(),
          src.documentId(),
          src.documentName(),
          src.pageNumber(),
          src.chunkIndex(),
          src.text());
    }
  }

  private Optional<ReviewDraft> queryDraft(String sql, Object... args) {
    try {
      ReviewDraft draft =
          jdbc.queryForObject(
              sql,
              (rs, rowNum) -> mapDraft(rs),
              args);
      if (draft == null) {
        return Optional.empty();
      }
      List<ReviewedQuestion> questions = loadQuestions(draft.courseCohortId(), draft.id());
      return Optional.of(
          new ReviewDraft(
              draft.id(),
              draft.generationRequestId(),
              draft.courseCohortId(),
              draft.version(),
              draft.status(),
              draft.basedOnVersion(),
              draft.createdBy(),
              draft.usage(),
              questions,
              draft.approvedBy(),
              draft.approvedAt(),
              draft.createdAt()));
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  private List<ReviewedQuestion> loadQuestions(UUID cohortId, UUID draftId) {
    String sql =
        SELECT
            + QUESTION_COLUMNS
            + " from llm.generation_draft_questions "
            + "where course_cohort_id = ? and draft_id = ? order by position asc";
    return jdbc.query(sql, (rs, rowNum) -> mapQuestion(rs), cohortId, draftId);
  }

  private ReviewDraft mapDraft(ResultSet rs) throws SQLException {
    ModelUsage usage =
        new ModelUsage(
            rs.getString("provider"),
            rs.getString("model"),
            rs.getString("prompt_version"),
            rs.getLong("input_tokens"),
            rs.getLong("output_tokens"),
            rs.getInt("model_calls"));
    return new ReviewDraft(
        rs.getObject("id", UUID.class),
        rs.getObject("generation_request_id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getInt("version"),
        DraftStatus.valueOf(rs.getString("status")),
        rs.getObject("based_on_version", Integer.class),
        rs.getObject("created_by", UUID.class),
        usage,
        List.of(),
        rs.getObject("approved_by", UUID.class),
        instant(rs, "approved_at"),
        instant(rs, "created_at"));
  }

  private ReviewedQuestion mapQuestion(ResultSet rs) throws SQLException {
    // Borradores viejos: QuestionType lee SINGLE_WORD y ESSAY.
    QuestionType type = QuestionType.fromStored(rs.getString("question_type"));
    SourceFragment source =
        new SourceFragment(
            rs.getObject("source_fragment_id", UUID.class),
            rs.getObject("source_document_id", UUID.class),
            rs.getString("source_document_name"),
            rs.getInt("source_page_number"),
            rs.getInt("source_chunk_index"),
            rs.getString("source_text"));
    return new ReviewedQuestion(
        rs.getObject("id", UUID.class),
        rs.getInt("position"),
        type,
        Difficulty.valueOf(rs.getString("difficulty")),
        rs.getString("statement"),
        readAnswer(type, rs.getString("answer_json")),
        ReviewStatus.valueOf(rs.getString("review_status")),
        rs.getBoolean("edited"),
        rs.getInt("regenerations_used"),
        readFailureReasons(rs.getString("failure_reasons_json")),
        source);
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime val = rs.getObject(column, OffsetDateTime.class);
    return val == null ? null : val.toInstant();
  }

  private String writeAnswer(QuestionAnswer answer) {
    if (answer == null) {
      return null;
    }
    try {
      if (answer instanceof QuestionAnswer.Choice c) {
        return mapper.writeValueAsString(
            Map.of(OPTIONS, c.options(), "correct_option_index", c.correctIndex()));
      }
      if (answer instanceof QuestionAnswer.TrueFalse tf) {
        return mapper.writeValueAsString(Map.of(CORRECT_ANSWER, tf.correct()));
      }
      if (answer instanceof QuestionAnswer.SingleWord sw) {
        return mapper.writeValueAsString(Map.of(CORRECT_ANSWER, sw.key()));
      }
      if (answer instanceof QuestionAnswer.Essay essay) {
        return mapper.writeValueAsString(Map.of("expected_answer", essay.expectedAnswer()));
      }
      if (answer instanceof QuestionAnswer.Matching matching) {
        return mapper.writeValueAsString(Map.of(PAIRS, matching.pairs().stream()
            .map(pair -> Map.of(LEFT, pair.left(), RIGHT, pair.right())).toList()));
      }
      if (answer instanceof QuestionAnswer.Ordering ordering) {
        return mapper.writeValueAsString(Map.of(ORDERED_ITEMS, ordering.orderedItems()));
      }
      if (answer instanceof QuestionAnswer.MissingWord missing) {
        return mapper.writeValueAsString(Map.of(TEXT, missing.text(), GAPS, missing.gaps().stream()
            .map(gap -> Map.of(OPTIONS, gap.options(), CORRECT_INDEX, gap.correctIndex())).toList()));
      }
      throw new IllegalArgumentException("Respuesta desconocida: " + answer.getClass());
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Error al serializar answer", e);
    }
  }

  private QuestionAnswer readAnswer(QuestionType type, String json) {
    if (json == null || json.isBlank()) {
      return null;
    }
    try {
      JsonNode node = mapper.readTree(json);
      return switch (type) {
        case MULTIPLE_CHOICE -> {
          List<String> options = new ArrayList<>();
          if (node.has(OPTIONS)) {
            node.get(OPTIONS).forEach(opt -> options.add(opt.asText()));
          }
          int correctIndex =
              node.has("correct_option_index")
                  ? node.get("correct_option_index").asInt()
                  : node.path("correctIndex").asInt(0);
          yield new QuestionAnswer.Choice(options, correctIndex);
        }
        case TRUE_FALSE -> {
          boolean val =
              node.has(CORRECT_ANSWER)
                  ? node.get(CORRECT_ANSWER).asBoolean()
                  : node.path("correct").asBoolean();
          yield new QuestionAnswer.TrueFalse(val);
        }
        case SHORT_ANSWER -> {
          String val =
              node.has(CORRECT_ANSWER)
                  ? node.get(CORRECT_ANSWER).asText()
                  : node.path("key").asText("");
          yield new QuestionAnswer.SingleWord(val);
        }
        case OPEN_ANSWER -> {
          String val =
              node.has("expected_answer")
                  ? node.get("expected_answer").asText()
                  : node.path("expectedAnswer").asText("");
          yield new QuestionAnswer.Essay(val);
        }
        case MATCHING -> {
          List<QuestionAnswer.Pair> pairs = new ArrayList<>();
          node.path(PAIRS).forEach(
              pair -> pairs.add(new QuestionAnswer.Pair(pair.path(LEFT).asText(""), pair.path(RIGHT).asText(""))));
          yield new QuestionAnswer.Matching(pairs);
        }
        case ORDERING -> new QuestionAnswer.Ordering(texts(node.path(ORDERED_ITEMS)));
        case MISSING_WORD -> {
          List<QuestionAnswer.Gap> gaps = new ArrayList<>();
          node.path(GAPS).forEach(
              gap -> gaps.add(new QuestionAnswer.Gap(texts(gap.path(OPTIONS)), gap.path(CORRECT_INDEX).asInt(0))));
          yield new QuestionAnswer.MissingWord(node.path(TEXT).asText(""), gaps);
        }
      };
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Error al leer respuesta JSON", e);
    }
  }

  private static List<String> texts(JsonNode node) {
    List<String> values = new ArrayList<>();
    node.forEach(value -> values.add(value.asText()));
    return values;
  }

  private String writeFailureReasons(List<String> reasons) {
    if (reasons == null || reasons.isEmpty()) {
      return null;
    }
    try {
      return mapper.writeValueAsString(reasons);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Error al serializar failure_reasons", e);
    }
  }

  private List<String> readFailureReasons(String json) {
    if (json == null || json.isBlank()) {
      return List.of();
    }
    try {
      return mapper.readValue(json, STRING_LIST);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Error al leer failure_reasons", e);
    }
  }
}
