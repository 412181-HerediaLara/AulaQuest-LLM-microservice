package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Directivas de skills del evaluador de intentos contra la base real (US #7638, tarea #7641):
 * cada curso ve solo sus skills activas y la resolución entra en el presupuesto de 20 ms.
 * La semilla es la de {@code V42__evaluator_skills_schema.sql}.
 */
class EvaluatorSkillDirectivesIT extends AbstractIntegrationIT {
  private static final int WARMUP = 20;
  private static final int SAMPLES = 200;
  private static final double P95 = 0.95;
  private static final long BUDGET_NANOS = 20_000_000L;

  @Autowired EvaluatorSkillRepository repository;

  private EvaluatorSkillDirectives enabled() {
    return new EvaluatorSkillDirectives(repository, true, 500, 2000);
  }

  @Test
  void aCourseWithoutOverridesGetsTheSkillsEnabledByDefault() {
    var resolved = enabled().resolve(UUID.randomUUID());

    assertThat(resolved.section())
        .contains("[Revisor de Calidad de Código]")
        .contains("[Verificador de Pruebas Automatizadas]")
        .doesNotContain("[Detector de Autonomía Pedagógica]")
        .doesNotContain("[Inspector de Arquitectura]");
  }

  @Test
  void eachCourseSeesOnlyItsOwnActiveSkills() {
    UUID mine = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    repository.updateCourseSkills(mine, List.of("architecture_linter"));
    repository.updateCourseSkills(other, List.of("student_autonomy"));

    var resolved = enabled().resolve(mine);

    assertThat(resolved.section())
        .contains("[Inspector de Arquitectura]")
        .doesNotContain("[Detector de Autonomía Pedagógica]")
        .doesNotContain("[Revisor de Calidad de Código]");
    assertThat(resolved.instructions()).hasSize(1);
  }

  @Test
  void aCourseThatTurnedEverythingOffGetsNoDirectives() {
    UUID course = UUID.randomUUID();
    repository.updateCourseSkills(course, List.of());

    assertThat(enabled().resolve(course).section()).isEmpty();
  }

  @Test
  void resolvingTheActiveSkillsOfACourseStaysUnderTwentyMilliseconds() {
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

    assertThat(nanos[(int) Math.ceil(SAMPLES * P95) - 1]).isLessThan(BUDGET_NANOS);
  }
}
