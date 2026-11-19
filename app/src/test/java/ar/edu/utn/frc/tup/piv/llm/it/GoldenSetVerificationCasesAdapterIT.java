package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.RubricDimension;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Los casos que el docente resolvió se suman al golden set en borrador contra Postgres real: respetan las
 * restricciones de la tabla, quedan al final y ligados a su intento, y una versión publicada no se toca. */
class GoldenSetVerificationCasesAdapterIT extends AbstractIntegrationIT {
  private static final String ORGANIZATION = "a0000000-0000-4000-8000-000000000001";
  private static final String SCORES = "{\"CLARITY\":50,\"AUTONOMY\":50}";

  @Autowired private GoldenSetVerificationCasesPort port;
  @Autowired private ObjectMapper json;

  private UUID goldenVersion(String state) {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families(id,scope,course_id,name,next_version,created_by_user_id,"
        + "organization_id) values (?,'COURSE',?,?,2,?,?::uuid)", family, course, "verif-" + family, TEACHER,
        ORGANIZATION);
    jdbc.update("insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,published_at)"
        + " values (?,?,1,?::llm.version_state,?," + ("DRAFT".equals(state) ? "null" : "now()") + ")", version, family, state, TEACHER);
    jdbc.update("insert into llm.golden_set_cases(golden_set_version_id,case_order,transcript,challenge_context,"
        + "author,reference_scores) values (?,0,'[{}]'::jsonb,'{}'::jsonb,'Doc',?::jsonb)", version, SCORES);
    return version;
  }

  private UUID rubric() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families(id,scope,course_id,name,next_version,created_by_user_id,"
        + "organization_id) values (?,'COURSE',?,?,2,?,?::uuid)", family, course, "r-" + family, TEACHER, ORGANIZATION);
    jdbc.update("insert into llm.rubric_version_v2(id,family_id,version_no,state,created_by_user_id,published_at,name)"
        + " values (?,?,1,'PUBLISHED',?,now(),'R')", version, family, TEACHER);
    for (String key : List.of("AUTONOMY", "CLARITY")) {
      jdbc.update("insert into llm.rubric_dimension_v2(rubric_version_id,dimension_key,label,criterion,anchors,weight)"
          + " values (?,?,?,'criterio',?::jsonb,50)", version, key, key,
          "{\"low\":{\"referenceScore\":20},\"medium\":{\"referenceScore\":50},\"high\":{\"referenceScore\":80}}");
    }
    return version;
  }

  @Test
  void aDraftGoldenSetShowsItsCasesAndAcceptsAVerificationCaseAtTheEndLinkedToItsAttempt() throws Exception {
    UUID version = goldenVersion("DRAFT");
    UUID attempt = UUID.randomUUID();

    assertThat(port.existingIfDraft(version)).hasValueSatisfying(existing -> assertThat(existing)
        .singleElement().satisfies(one -> {
          assertThat(one.scores()).containsEntry("CLARITY", 50);
          assertThat(one.attemptId()).isNull();
        }));

    port.append(version, json.readTree("[{\"role\":\"user\",\"content\":\"hola\"}]"),
        Map.of("CLARITY", 70, "AUTONOMY", 40), attempt);

    var existing = port.existingIfDraft(version).orElseThrow();
    assertThat(existing).hasSize(2);
    assertThat(existing.get(1).attemptId()).isEqualTo(attempt);
    assertThat(existing.get(1).scores()).containsEntry("CLARITY", 70).containsEntry("AUTONOMY", 40);
    Map<String, Object> row = jdbc.queryForMap("select case_order, review_state, author, challenge_context::text as c"
        + " from llm.golden_set_cases where golden_set_version_id = ? order by case_order desc limit 1", version);
    assertThat(row.get("case_order")).isEqualTo(1);
    assertThat(row.get("review_state")).isEqualTo("REVIEWED");
    assertThat(row.get("author")).isEqualTo("verificacion-docente");
  }

  @Test
  void aPublishedVersionIsNeverOfferedForChanges() {
    assertThat(port.existingIfDraft(goldenVersion("PUBLISHED"))).isEmpty();
  }

  @Test
  void theRubricDimensionsComeWithTheirAscendingAnchors() {
    var dimensions = port.dimensions(rubric());

    assertThat(dimensions).extracting(RubricDimension::key).containsExactly("AUTONOMY", "CLARITY");
    assertThat(dimensions).allSatisfy(dimension -> assertThat(dimension.anchors()).containsExactly(20, 50, 80));
  }
}
