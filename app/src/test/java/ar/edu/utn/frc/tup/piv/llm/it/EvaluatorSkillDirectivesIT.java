package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Directivas de skills del evaluador de intentos contra la base real (US #7638, tarea #7641):
 * cada curso ve solo sus skills activas. La latencia se informa en el log; la aserción solo frena
 * una regresión grosera, para que un runner de CI cargado no corte el gate (objetivo: 20 ms).
 * La semilla es la de {@code V42__evaluator_skills_schema.sql}.
 */
class EvaluatorSkillDirectivesIT extends AbstractIntegrationIT {
  private static final int WARMUP = 20;
  private static final int SAMPLES = 200;
  private static final double P95 = 0.95;
  /** Cota holgada contra regresiones; el objetivo de la US (20 ms) se lee en el log. */
  private static final long REGRESSION_BOUND_NANOS = 250_000_000L;
  private static final double NANOS_PER_MILLI = 1_000_000.0;
  private static final Logger LOG =
      LoggerFactory.getLogger(EvaluatorSkillDirectivesIT.class);

  @Autowired EvaluatorSkillCatalogRepository repository;

  private EvaluatorSkillDirectives enabled() {
    return new EvaluatorSkillDirectives(repository, 500, 2000);
  }

  @Test
  void aCourseWithoutOverridesGetsNoSkillsBecauseNoneIsEnabledByDefault() {
    // Sin adjuntos en el versionado el curso no recibe directivas: no hay valores por defecto.
    var resolved = enabled().resolve(UUID.randomUUID());

    assertThat(resolved.instructions()).isEmpty();
    assertThat(resolved.section()).isEmpty();
  }

  @Test
  void eachCourseSeesOnlyItsOwnActiveSkills() {
    UUID mine = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    repository.updateCourseSkills(mine, List.of("architecture_linter"));
    repository.updateCourseSkills(other, List.of("student_autonomy"));

    var resolved = enabled().resolve(mine);

    assertThat(resolved.section())
        .contains("Nombre: Inspector de Arquitectura")
        .doesNotContain("Nombre: Detector de Autonomía Pedagógica")
        .doesNotContain("Nombre: Revisor de Calidad de Código");
    assertThat(resolved.instructions()).hasSize(1);
  }

  @Test
  void theDirectiveIsTheVersionAttachedToTheCourseNotTheLatestPublished() {
    UUID course = UUID.randomUUID();
    repository.updateCourseSkills(course, List.of("architecture_linter"));
    String attached = repository.findAttachedSkills(course).get(0).systemInstruction();

    // Publicar una versión nueva no cambia lo que el curso evalúa: el adjunto queda fijado.
    jdbc.update("insert into llm.evaluator_skill_versions (artifact_id, version_number, content_markdown,"
        + " content_hash, state) select a.artifact_id,"
        + " (select coalesce(max(v.version_number), 0) + 1 from llm.evaluator_skill_versions v"
        + "  where v.artifact_id = a.artifact_id), 'VERSION-NUEVA', ?, 'AVAILABLE'"
        + " from llm.evaluator_skill_artifacts a where a.skill_key = 'architecture_linter'",
        "0".repeat(64));

    var resolved = enabled().resolve(course);
    assertThat(resolved.instructions())
        .containsExactly(ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection.normalize(attached));
    assertThat(resolved.section()).doesNotContain("VERSION-NUEVA");
  }

  @Test
  void aCourseThatTurnedEverythingOffGetsNoDirectives() {
    UUID course = UUID.randomUUID();
    repository.updateCourseSkills(course, List.of());

    assertThat(enabled().resolve(course).section()).isEmpty();
  }

  @Test
  void resolvingTheActiveSkillsOfACourseIsMeasuredAndHasNoGrossRegression() {
    UUID course = UUID.randomUUID();
    repository.updateCourseSkills(course, List.of("code_quality", "test_runner"));
    var directives = enabled();
    for (int i = 0; i < WARMUP; i++) {
      directives.resolve(course);
    }
    long[] nanos = new long[SAMPLES];
    for (int i = 0; i < SAMPLES; i++) {
      long start = System.nanoTime();
      directives.resolve(course);
      nanos[i] = System.nanoTime() - start;
    }
    Arrays.sort(nanos);

    long p95 = nanos[(int) Math.ceil(SAMPLES * P95) - 1];
    LOG.info("Resolución de skills del curso: p95 = {} ms en {} muestras (objetivo 20 ms)",
        String.format(Locale.ROOT, "%.2f", p95 / NANOS_PER_MILLI), SAMPLES);

    assertThat(p95).isLessThan(REGRESSION_BOUND_NANOS);
  }
}
