package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationScoreCorrectionPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persiste la corrección de puntajes: lectura de la corrida original, de sus
 * casos y salidas guardadas, creación de la corrida derivada y apuntado de los
 * borradores abiertos al golden set nuevo. */
@Repository
public class CalibrationScoreCorrectionRepository implements CalibrationScoreCorrectionPort {
  /** Filas que inserta la corrida derivada. */
  private static final int EXPECTED_INSERT_COUNT = 1;
  /** Plantilla JDBC del datasource propio del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializador JSON para leer las columnas jsonb. */
  private final ObjectMapper json;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param jsonParam serializador JSON */
  public CalibrationScoreCorrectionRepository(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<RunRef> findRun(UUID courseId, UUID runId) {
    return jdbc.query(
        """
select id, state::text as state, stage, golden_set_version_id, rubric_version_id, model_deployment_id,
  profile_snapshot_id, calibration_seed, calibration_draft_id
from llm.calibration_runs where course_id = ? and id = ?
""",
        (rs, row) -> new RunRef(
            new RunMeta(rs.getObject("id", UUID.class), rs.getString("state"), rs.getString("stage"),
                rs.getObject("calibration_seed", Long.class), rs.getObject("calibration_draft_id", UUID.class)),
            new RunTargets(rs.getObject("golden_set_version_id", UUID.class),
                rs.getObject("rubric_version_id", UUID.class), rs.getObject("model_deployment_id", UUID.class),
                rs.getObject("profile_snapshot_id", UUID.class))),
        courseId, runId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<CaseRef> cases(UUID versionId) {
    return jdbc.query(
        """
select id, case_order, transcript::text as transcript, challenge_context::text as challenge_context,
  safe_metadata::text as safe_metadata, author, reference_scores::text as reference_scores,
  score_justifications::text as score_justifications, score_sources::text as score_sources
from llm.golden_set_cases where golden_set_version_id = ? order by case_order
""",
        (rs, row) -> new CaseRef(rs.getObject("id", UUID.class), rs.getInt("case_order"),
            new CaseContent(parse(rs.getString("transcript")), parse(rs.getString("challenge_context")),
                parse(rs.getString("safe_metadata")), rs.getString("author")),
            new CaseScores(readScores(rs.getString("reference_scores")),
                parse(rs.getString("score_justifications")), readStrings(rs.getString("score_sources")))),
        versionId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CalibrationRunExecutionPort.ReusedCase> savedOutput(UUID runId, UUID goldenCaseId) {
    return jdbc.query(
        """
select model_scores::text as model_scores, repetition_scores::text as repetition_scores
from llm.calibration_case_results where calibration_run_id = ? and golden_set_case_id = ?
""",
        (rs, row) -> new CalibrationRunExecutionPort.ReusedCase(readScores(rs.getString("model_scores")),
            readRepetitions(rs.getString("repetition_scores"))),
        runId, goldenCaseId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public UUID createDerivedRun(DerivedRunRequest request) {
    UUID id = UUID.randomUUID();
    int inserted = jdbc.update(
        """
insert into llm.calibration_runs(id, course_id, rubric_version_id, golden_set_version_id, model_deployment_id,
  reason, created_by_user_id, idempotency_key, stage, calibration_seed, parent_run_id, rerun_case_orders,
  profile_snapshot_id)
select ?, p.course_id, p.rubric_version_id, ?, p.model_deployment_id, 'SCORE_CORRECTION', ?, ?, p.stage,
  p.calibration_seed, p.id, cast(? as integer[]), p.profile_snapshot_id
from llm.calibration_runs p where p.id = ? and p.course_id = ?
""",
        id, request.goldenSetVersionId(), request.actorId(), request.idempotencyKey(),
        toIntArray(request.rerunCaseOrders()), request.parentRunId(), request.courseId());
    if (inserted != EXPECTED_INSERT_COUNT) {
      throw new IllegalStateException("La corrida original no pertenece al curso");
    }
    inheritFrozenInputs(id, request.parentRunId());
    return id;
  }

  // La derivada rige igual que la original (misma rúbrica, mismo perfil, mismo
  // modelo): hereda lo que la original congeló al empezar. Sin esto la derivada
  // apunta a un perfil con skills pero no tiene su foto, y el intento que ella
  // gobierna se evalúa sin las pautas del docente, sin sus reglas y con la guía
  // vigente en vez de la certificada.
  private void inheritFrozenInputs(UUID derivedId, UUID parentId) {
    jdbc.update(
        """
insert into llm.calibration_skill_snapshots(snapshot_id, calibration_run_id, skill_version_id, skill_key,
  version_number, display_name, content_markdown, content_hash, execution_order, captured_at)
select gen_random_uuid(), ?, skill_version_id, skill_key, version_number, display_name, content_markdown,
  content_hash, execution_order, captured_at
from llm.calibration_skill_snapshots where calibration_run_id = ?
on conflict (calibration_run_id, skill_version_id) do nothing
""", derivedId, parentId);
    jdbc.update(
        """
insert into llm.calibration_teacher_rule_sets(calibration_run_id, organization_id, course_cohort_id, version)
select ?, organization_id, course_cohort_id, version
from llm.calibration_teacher_rule_sets where calibration_run_id = ?
on conflict (calibration_run_id) do nothing
""", derivedId, parentId);
    jdbc.update(
        """
insert into llm.calibration_base_guides(calibration_run_id, organization_id, guide_version_id, version, content_hash)
select ?, organization_id, guide_version_id, version, content_hash
from llm.calibration_base_guides where calibration_run_id = ?
on conflict (calibration_run_id) do nothing
""", derivedId, parentId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> derivedRunForKey(UUID courseId, UUID idempotencyKey) {
    return jdbc.query("select id from llm.calibration_runs where course_id = ? and idempotency_key = ?",
        (rs, row) -> rs.getObject("id", UUID.class), courseId, idempotencyKey).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public int casesToReevaluate(UUID derivedRunId) {
    Integer count = jdbc.queryForObject(
        """
select count(*) from llm.calibration_runs d
join llm.golden_set_cases gd on gd.golden_set_version_id = d.golden_set_version_id
where d.id = ? and not exists (
  select 1 from llm.calibration_runs p
  join llm.golden_set_cases gp on gp.golden_set_version_id = p.golden_set_version_id and gp.case_order = gd.case_order
  join llm.calibration_case_results r on r.calibration_run_id = p.id and r.golden_set_case_id = gp.id
  where p.id = d.parent_run_id and (d.rerun_case_orders is null or not (gd.case_order = any(d.rerun_case_orders))))
""",
        Integer.class, derivedRunId);
    return count == null ? 0 : count;
  }

  /** {@inheritDoc} */
  @Override
  public boolean usesModelAcceptedReferences(UUID goldenSetVersionId) {
    Boolean found = jdbc.queryForObject(
        "select exists(select 1 from llm.golden_set_cases where golden_set_version_id = ?"
            + " and score_sources::text like '%MODEL_ACCEPTED%')",
        Boolean.class, goldenSetVersionId);
    return Boolean.TRUE.equals(found);
  }

  /** {@inheritDoc} */
  @Override
  public void repointOpenDrafts(UUID courseId, UUID fromVersionId, UUID toVersionId) {
    jdbc.update(
        """
update llm.calibration_draft_resources r set resource_id = ?, resource_version_id = ?
where r.resource_kind = 'GOLDEN_SET' and r.resource_id = ?
  and r.draft_id in (select d.draft_id from llm.calibration_drafts d where d.course_id = ? and d.state = 'DRAFT')
""",
        toVersionId, toVersionId, fromVersionId, courseId);
  }

  private String toIntArray(List<Integer> values) {
    if (values == null) {
      return null;
    }
    StringBuilder array = new StringBuilder("{");
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        array.append(',');
      }
      array.append(values.get(i));
    }
    return array.append('}').toString();
  }

  private JsonNode parse(String value) {
    try {
      return value == null ? json.nullNode() : json.readTree(value);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("JSON inválido en el golden set", failure);
    }
  }

  private Map<String, Integer> readScores(String value) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    Iterator<Map.Entry<String, JsonNode>> fields = parse(value).fields();
    fields.forEachRemaining(field -> scores.put(field.getKey(), field.getValue().asInt()));
    return scores;
  }

  private Map<String, String> readStrings(String value) {
    Map<String, String> sources = new LinkedHashMap<>();
    Iterator<Map.Entry<String, JsonNode>> fields = parse(value).fields();
    fields.forEachRemaining(field -> sources.put(field.getKey(), field.getValue().asText()));
    return sources;
  }

  private List<Map<String, Integer>> readRepetitions(String value) {
    List<Map<String, Integer>> repetitions = new ArrayList<>();
    if (value != null) {
      parse(value).forEach(node -> repetitions.add(readScores(node.toString())));
    }
    return value == null ? null : repetitions;
  }
}
