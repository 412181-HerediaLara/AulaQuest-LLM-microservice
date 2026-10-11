package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusOverlap;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;

/** MOD-H09 (H09-T04) contra la base real: la versión 1 del corpus sale de los dos
 * {@code .jsonl}, queda auditada y arrancar de nuevo no duplica nada. */
class ModerationCorpusSeedIT extends AbstractIntegrationIT {
  private static final String SEEDED_REFS = "case_ref ~ '^[cg]-[0-9]+$'";

  @Autowired private List<ApplicationRunner> runners;

  @Test
  void theStartupSeedLoadsEveryCaseOfBothFilesAsVersionOne() throws IOException {
    assertThat(count("moderation_corpus_cases", "dataset = 'CALIBRATION' and " + SEEDED_REFS))
        .isEqualTo(lines("calibration-set.jsonl").size());
    assertThat(count("moderation_corpus_cases", "dataset = 'GOLDEN' and " + SEEDED_REFS))
        .isEqualTo(lines("golden-set.jsonl").size());
    assertThat(count("moderation_corpus_audit", "action = 'SEED' and corpus_version = 1"))
        .isGreaterThanOrEqualTo(160);
  }

  @Test
  void everyStoredCaseMatchesItsLineInTheFile() throws IOException {
    for (String line : lines("calibration-set.jsonl")) {
      assertMatches("CALIBRATION", json.readTree(line));
    }
    for (String line : lines("golden-set.jsonl")) {
      assertMatches("GOLDEN", json.readTree(line));
    }
  }

  @Test
  void theSecondAnnotationOfEveryDoubtfulCaseIsKept() {
    assertThat(
            count("moderation_corpus_cases", "second_annotation is not null and " + SEEDED_REFS))
        .isEqualTo(28);
    assertThat(count("moderation_corpus_cases", "dataset = 'CALIBRATION' and second_annotation is not null and " + SEEDED_REFS))
        .isEqualTo(12);
    assertThat(count("moderation_corpus_cases", "dataset = 'GOLDEN' and second_annotation is not null and " + SEEDED_REFS))
        .isEqualTo(16);
  }

  @Test
  void startingAgainFillsInTheSecondAnnotationOfACaseSeededWithoutIt() throws IOException {
    JsonNode row =
        lines("calibration-set.jsonl").stream()
            .map(l -> parse(l))
            .filter(r -> r.hasNonNull("second_annotation"))
            .findFirst()
            .orElseThrow();
    String ref = row.get("id").asText();
    jdbc.update(
        "update llm.moderation_corpus_cases set second_annotation = null"
            + " where dataset = 'CALIBRATION' and case_ref = ?",
        ref);

    ApplicationArguments none = new DefaultApplicationArguments();
    runners.stream()
        .filter(r -> r.getClass().getSimpleName().equals("ModerationCorpusSeeder"))
        .forEach(r -> run(r, none));

    assertThat(
            jdbc.queryForObject(
                "select second_annotation from llm.moderation_corpus_cases"
                    + " where dataset = 'CALIBRATION' and case_ref = ?",
                String.class,
                ref))
        .isEqualTo(row.get("second_annotation").asText());
  }

  private JsonNode parse(String line) {
    try {
      return json.readTree(line);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  @Test
  void startingAgainDoesNotDuplicateCasesNorTheirAudit() {
    int cases = count("moderation_corpus_cases", SEEDED_REFS);
    int audit = count("moderation_corpus_audit", "action = 'SEED' and " + SEEDED_REFS);
    ApplicationArguments none = new DefaultApplicationArguments();

    runners.stream()
        .filter(r -> r.getClass().getSimpleName().equals("ModerationCorpusSeeder"))
        .forEach(r -> run(r, none));

    assertThat(count("moderation_corpus_cases", SEEDED_REFS)).isEqualTo(cases);
    assertThat(count("moderation_corpus_audit", "action = 'SEED' and " + SEEDED_REFS))
        .isEqualTo(audit);
  }

  private void assertMatches(String dataset, JsonNode row) {
    Map<String, Object> stored =
        jdbc.queryForMap(
            "select candidate, candidate_normalized, category, expected_severity,"
                + " expected_block, doubtful, notes, second_annotation,"
                + " context::text as context from"
                + " llm.moderation_corpus_cases where dataset = ? and case_ref = ?",
            dataset,
            row.get("id").asText());
    assertThat(stored.get("candidate")).isEqualTo(row.get("candidate").asText());
    assertThat(stored.get("candidate_normalized"))
        .isEqualTo(CorpusOverlap.normalize(row.get("candidate").asText()));
    assertThat(stored.get("category")).isEqualTo(row.get("category").asText());
    assertThat(stored.get("expected_severity")).isEqualTo(row.get("expected_severity").asText());
    assertThat(stored.get("expected_block")).isEqualTo(row.get("expected_block").asBoolean());
    assertThat(stored.get("doubtful")).isEqualTo(row.path("doubtful").asBoolean(false));
    assertThat(stored.get("notes")).isEqualTo(row.hasNonNull("notes") ? row.get("notes").asText() : null);
    assertThat(stored.get("second_annotation"))
        .as("second_annotation de %s", row.get("id").asText())
        .isEqualTo(row.hasNonNull("second_annotation") ? row.get("second_annotation").asText() : null);
    try {
      assertThat(json.readTree((String) stored.get("context"))).isEqualTo(row.get("context"));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private int count(String table, String where) {
    return jdbc.queryForObject(
        "select count(*) from llm." + table + " where " + where, Integer.class);
  }

  private static void run(ApplicationRunner runner, ApplicationArguments args) {
    try {
      runner.run(args);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static List<String> lines(String file) throws IOException {
    try (InputStream in = new ClassPathResource("moderation/seed/" + file).getInputStream()) {
      return Arrays.stream(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R"))
          .filter(l -> !l.isBlank())
          .toList();
    }
  }
}
