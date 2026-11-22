package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationPresetCatalogPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de la biblioteca comunitaria de plantillas y su clonado. */
@Repository
public class EvaluationPresetRepository implements EvaluationPresetCatalogPort {
  /** Filtro de visibilidad con cursos autorizados por courses-service. */
  private static final String VISIBLE =
      "(visibility = 'PUBLIC' or (visibility = 'PRIVATE' and author_user_id = ?)"
          + " or (visibility = 'COURSE' and course_id = any(?)))";
  /** Filtro de búsqueda por texto en título o descripción. */
  private static final String MATCHES = " and (title ilike ? or description ilike ?)";
  /** Columnas de la tarjeta del catálogo. */
  private static final String SUMMARY_COLUMNS =
      "select id, title, author_name, visibility,"
          + " coalesce(jsonb_array_length(rubric_snapshot -> 'dimensions'), 0) as dimension_count,"
          + " coalesce(jsonb_array_length(golden_set_snapshot -> 'cases'), 0) as case_count,"
          + " created_at from llm.evaluation_presets where ";
  /** Largo máximo de nombres de rúbrica y Golden Set (VARCHAR(160)). */
  private static final int MAX_NAME_LENGTH = 160;
  /** Largo del sufijo que distingue familias de Golden Set clonadas. */
  private static final int SUFFIX_LENGTH = 8;
  /** Columna de identificador. */
  private static final String COL_ID = "id";
  /** Columna de curso propietario. */
  private static final String COL_COURSE_ID = "course_id";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializa y deserializa los snapshots JSONB. */
  private final ObjectMapper mapper;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param mapperParam serializador de snapshots. */
  public EvaluationPresetRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
  }

  /** @param userId usuario que consulta.
   * @param query texto a buscar en título o descripción, opcional.
   * @param page número de página (desde 0).
   * @param size tamaño de página.
   * @return tarjetas visibles para el usuario, de la más nueva a la vieja. */
  public List<PresetSummary> findAvailable(UUID userId, String query, int page, int size) {
    return findAvailable(userId, List.of(), query, page, size);
  }

  /** @param userId usuario que consulta.
   * @param courseIds cursos activos visibles para el usuario.
   * @param query texto a buscar, opcional.
   * @param page página desde cero.
   * @param size tamaño de página.
   * @return las tarjetas visibles. */
  @Override
  public List<PresetSummary> findAvailable(
      UUID userId, List<UUID> courseIds, String query, int page, int size) {
    String pattern = pattern(query);
    String sql = SUMMARY_COLUMNS + VISIBLE + (pattern == null ? "" : MATCHES)
        + " order by created_at desc, id limit ? offset ?";
    long offset = (long) page * size;
    Object[] args = pattern == null
        ? new Object[] {userId, courseIds.toArray(UUID[]::new), size, offset}
        : new Object[] {userId, courseIds.toArray(UUID[]::new), pattern, pattern, size, offset};
    return jdbc.query(
        sql,
        (rs, row) -> new PresetSummary(
            rs.getObject(COL_ID, UUID.class),
            rs.getString("title"),
            rs.getString("author_name"),
            PresetVisibility.valueOf(rs.getString("visibility")),
            rs.getInt("dimension_count"),
            rs.getInt("case_count"),
            rs.getTimestamp("created_at").toInstant()),
        args);
  }

  /** @param userId usuario que consulta.
   * @param query texto a buscar en título o descripción, opcional.
   * @return cantidad de plantillas visibles para el usuario. */
  public int countAvailable(UUID userId, String query) {
    return countAvailable(userId, List.of(), query);
  }

  /** @param userId usuario que consulta.
   * @param courseIds cursos activos visibles para el usuario.
   * @param query texto a buscar, opcional.
   * @return cantidad de plantillas visibles. */
  @Override
  public int countAvailable(UUID userId, List<UUID> courseIds, String query) {
    String pattern = pattern(query);
    String sql = "select count(*) from llm.evaluation_presets where " + VISIBLE
        + (pattern == null ? "" : MATCHES);
    Object[] args = pattern == null ? new Object[] {userId, courseIds.toArray(UUID[]::new)}
        : new Object[] {userId, courseIds.toArray(UUID[]::new), pattern, pattern};
    Integer count = jdbc.queryForObject(sql, Integer.class, args);
    return count == null ? 0 : count;
  }

  /** @param id plantilla buscada.
   * @param userId usuario que consulta.
   * @return la plantilla si existe y es visible para el usuario. */
  public Optional<PresetDetail> findByIdAndVisible(UUID id, UUID userId) {
    return findByIdAndVisible(id, userId, List.of());
  }

  /** @param id plantilla buscada.
   * @param userId usuario que consulta.
   * @param courseIds cursos con membresía activa.
   * @return la plantilla si existe y es visible para el llamador. */
  @Override
  public Optional<PresetDetail> findByIdAndVisible(UUID id, UUID userId, List<UUID> courseIds) {
    return jdbc.query(
            "select id, title, description, author_user_id, author_name, visibility, rubric_snapshot,"
                + " suggested_user_prompt, golden_set_snapshot, created_at, course_id"
                + " from llm.evaluation_presets where id = ? and " + VISIBLE,
            (rs, row) -> new PresetDetail(
                rs.getObject(COL_ID, UUID.class), rs.getString("title"), rs.getString("description"),
                rs.getObject("author_user_id", UUID.class), rs.getString("author_name"),
                PresetVisibility.valueOf(rs.getString("visibility")), rs.getObject(COL_COURSE_ID, UUID.class),
                read(rs.getString("rubric_snapshot")), rs.getString("suggested_user_prompt"),
                read(rs.getString("golden_set_snapshot")), rs.getTimestamp("created_at").toInstant()),
            id, userId, courseIds.toArray(UUID[]::new))
        .stream().findFirst();
  }

  /** @param preset plantilla a guardar, con su fecha de creación. */
  public void save(PresetDetail preset) {
    jdbc.update(
        """
        insert into llm.evaluation_presets
          (id, title, description, author_user_id, author_name, visibility, course_id, rubric_snapshot,
           suggested_user_prompt, golden_set_snapshot, created_at)
        values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, cast(? as jsonb), ?)
        """,
        preset.id(),
        preset.title(),
        preset.description(),
        preset.authorUserId(),
        preset.authorName(),
        preset.visibility().name(),
        preset.courseId(),
        preset.rubricSnapshot().toString(),
        preset.suggestedUserPrompt(),
        preset.goldenSetSnapshot() == null ? null : preset.goldenSetSnapshot().toString(),
        Timestamp.from(preset.createdAt()));
  }

  /** Lee como origen una rúbrica modular publicada de un curso o desafío.
   * @param versionId versión de rúbrica.
   * @return curso, nombre, prompt y dimensiones, si es modular y publicada. */
  public Optional<RubricSource> findPublishedModularRubric(UUID versionId) {
    return jdbc.query(
            """
            select f.course_id, v.name, v.user_prompt,
                   coalesce((select jsonb_agg(jsonb_build_object(
                       'key', d.dimension_key, 'label', d.label, 'criterion', d.criterion,
                       'anchors', d.anchors, 'weight', d.weight, 'displayOrder', d.display_order)
                     order by d.display_order, d.dimension_key)
                     from llm.rubric_custom_dimensions d where d.rubric_version_id = v.id),
                   '[]'::jsonb) as dimensions
            from llm.rubric_version_v2 v
            join llm.rubric_families f on f.id = v.family_id
            where v.id = ? and v.state = 'PUBLISHED' and v.rubric_kind = 'MODULAR_CUSTOM'
              and f.course_id is not null
            """,
            (rs, row) -> new RubricSource(
                rs.getObject(COL_COURSE_ID, UUID.class),
                rs.getString("name"),
                rs.getString("user_prompt"),
                read(rs.getString("dimensions"))),
            versionId)
        .stream()
        .findFirst();
  }

  /** @param versionId versión de Golden Set.
   * @return curso y casos, si es de un curso, publicada y no eliminada. */
  public Optional<GoldenSetSource> findPublishedGoldenSet(UUID versionId) {
    return jdbc.query(
            """
            select f.course_id,
                   coalesce((select jsonb_agg(jsonb_build_object(
                       'transcript', c.transcript, 'challengeContext', c.challenge_context,
                       'referenceScores', c.reference_scores, 'reviewState', c.review_state)
                     order by c.case_order)
                     from llm.golden_set_cases c where c.golden_set_version_id = v.id),
                   '[]'::jsonb) as cases
            from llm.golden_set_versions v
            join llm.golden_set_families f on f.id = v.family_id
            where v.id = ? and v.state = 'PUBLISHED' and f.scope = 'COURSE'
              and f.deleted_at is null and v.deleted_at is null
            """,
            (rs, row) -> new GoldenSetSource(
                rs.getObject(COL_COURSE_ID, UUID.class), read(rs.getString("cases"))),
            versionId)
        .stream()
        .findFirst();
  }

  /** Crea en el curso destino una familia con un borrador modular.
   * @param courseId curso destino.
   * @param name nombre de la rúbrica.
   * @param userPrompt mensaje orientador.
   * @param actorId docente que clona.
   * @return identificadores del borrador creado. */
  public ClonedDraft createModularRubricDraft(
      UUID courseId, String name, String userPrompt, UUID actorId) {
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rubric_families (id, scope, course_id, next_version, created_by_user_id)"
            + " values (?, 'COURSE', ?, 2, ?)",
        familyId,
        courseId,
        actorId);
    jdbc.update(
        """
        insert into llm.rubric_version_v2
          (id, family_id, version_no, name, rubric_kind, user_prompt, created_by_user_id)
        values (?, ?, 1, ?, 'MODULAR_CUSTOM', ?, ?)
        """,
        versionId,
        familyId,
        truncate(name, MAX_NAME_LENGTH),
        userPrompt,
        actorId);
    return new ClonedDraft(familyId, versionId);
  }

  /** @param versionId borrador de rúbrica destino.
   * @param dimensions dimensiones de la foto, en su orden. */
  public void insertCustomDimensions(UUID versionId, List<DimensionSnapshot> dimensions) {
    for (int order = 0; order < dimensions.size(); order++) {
      DimensionSnapshot dimension = dimensions.get(order);
      jdbc.update(
          """
          insert into llm.rubric_custom_dimensions
            (rubric_version_id, dimension_key, label, criterion, anchors, weight, display_order)
          values (?, ?, ?, ?, cast(? as jsonb), ?, ?)
          """,
          versionId,
          dimension.key(),
          dimension.label(),
          dimension.criterion(),
          dimension.anchors().toString(),
          dimension.weight(),
          order);
    }
  }

  /** Crea en el curso destino un borrador de Golden Set con sus casos.
   * @param courseId curso destino.
   * @param name nombre base del Golden Set.
   * @param cases casos de la foto, en su orden.
   * @param actorId docente que clona; queda como autor de los casos copiados.
   * @return identificadores del borrador creado. */
  public ClonedDraft createGoldenSetDraft(
      UUID courseId, String name, List<CaseSnapshot> cases, UUID actorId) {
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    // El nombre es único por curso: el sufijo evita chocar al reclonar.
    String suffix = " · " + versionId.toString().substring(0, SUFFIX_LENGTH);
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, course_id, name, next_version,"
            + " created_by_user_id) values (?, 'COURSE', ?, ?, 2, ?)",
        familyId,
        courseId,
        truncate(name, MAX_NAME_LENGTH - suffix.length()) + suffix,
        actorId);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, created_by_user_id)"
            + " values (?, ?, 1, ?)",
        versionId,
        familyId,
        actorId);
    for (int order = 0; order < cases.size(); order++) {
      CaseSnapshot snapshot = cases.get(order);
      jdbc.update(
          """
          insert into llm.golden_set_cases
            (golden_set_version_id, case_order, review_state, transcript, challenge_context,
             author, reference_scores)
          values (?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, cast(? as jsonb))
          """,
          versionId,
          order,
          snapshot.reviewState(),
          snapshot.transcript().toString(),
          snapshot.challengeContext() == null ? "{}" : snapshot.challengeContext().toString(),
          actorId.toString(),
          snapshot.referenceScores().toString());
    }
    return new ClonedDraft(familyId, versionId);
  }

  private JsonNode read(String json) {
    if (json == null) {
      return null;
    }
    try {
      return mapper.readTree(json);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo leer un snapshot almacenado", exception);
    }
  }

  private static String pattern(String query) {
    return query == null || query.isBlank() ? null : "%" + query.trim() + "%";
  }

  private static String truncate(String value, int maxLength) {
    return value.length() <= maxLength ? value : value.substring(0, maxLength);
  }

  /** @param courseId curso propietario de la rúbrica.
   * @param name nombre de la versión.
   * @param userPrompt mensaje orientador.
   * @param dimensions dimensiones como arreglo JSON. */
  public record RubricSource(UUID courseId, String name, String userPrompt, JsonNode dimensions) { }

  /** @param courseId curso propietario del Golden Set.
   * @param cases casos como arreglo JSON. */
  public record GoldenSetSource(UUID courseId, JsonNode cases) { }

  /** @param familyId familia creada.
   * @param versionId versión borrador creada. */
  public record ClonedDraft(UUID familyId, UUID versionId) { }

  /** @param kind tipo de rúbrica.
   * @param name nombre de la rúbrica de origen.
   * @param userPrompt mensaje orientador.
   * @param dimensions dimensiones de la rúbrica. */
  public record RubricSnapshot(
      String kind, String name, String userPrompt, List<DimensionSnapshot> dimensions) { }

  /** @param key clave libre de la dimensión.
   * @param label título.
   * @param criterion criterio de evaluación.
   * @param anchors anclas baja/media/alta.
   * @param weight peso.
   * @param displayOrder orden de presentación en el origen. */
  public record DimensionSnapshot(
      String key,
      String label,
      String criterion,
      JsonNode anchors,
      BigDecimal weight,
      Integer displayOrder) { }

  /** @param cases casos del Golden Set. */
  public record GoldenSetSnapshot(List<CaseSnapshot> cases) { }

  /** @param transcript transcripción anonimizada.
   * @param challengeContext contexto del desafío.
   * @param referenceScores puntajes de referencia del docente.
   * @param reviewState estado de revisión del caso. */
  public record CaseSnapshot(
      JsonNode transcript, JsonNode challengeContext, JsonNode referenceScores, String reviewState) { }
}
