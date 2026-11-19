package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** Resolves the migration classpath and guards V178 registration. */
class FlywayMigrationResolutionTest {
  private static final Pattern VERSION = Pattern.compile("^V(\\d+)__.*\\.sql$");

  @Test
  void everyMigrationHasAUniqueVersionAndV178IsRegistered() throws IOException {
    Resource[] resources = new PathMatchingResourcePatternResolver()
        .getResources("classpath:db/migration/V*.sql");
    Set<String> versions = new TreeSet<>();
    List<String> names = java.util.Arrays.stream(resources)
        .map(Resource::getFilename)
        .filter(java.util.Objects::nonNull)
        .sorted()
        .toList();

    for (String name : names) {
      Matcher matcher = VERSION.matcher(name);
      assertThat(matcher.matches()).as(name).isTrue();
      assertThat(versions.add(matcher.group(1))).as("duplicate version in " + name).isTrue();
    }
    assertThat(versions).contains("169", "178");
  }

  @Test
  void evaluationDoubtsMigrationIsRegisteredAsV301() throws IOException {
    Resource[] resources = new PathMatchingResourcePatternResolver()
        .getResources("classpath:db/migration/V301__evaluation_doubts.sql");
    assertThat(resources).hasSize(1);
    assertThat(resources[0].exists()).isTrue();
  }

  /** V303 nunca existió (la cabeza es V311): el plan la reservó y no hizo falta (la unificación de skills ya estaba desde V294).
   * Flyway admite el hueco; lo que importa es que nadie la cree a posteriori con un número ya aplicado. */
  @Test
  void v303IsAnIntentionalGapAndTheEvaluatorMigrationsAreContiguousOtherwise() throws IOException {
    var resolver = new PathMatchingResourcePatternResolver();
    assertThat(resolver.getResources("classpath:db/migration/V303__*.sql")).isEmpty();
    for (String version : new String[] {"301", "302", "304", "305", "306", "307", "308", "311"}) {
      assertThat(resolver.getResources("classpath:db/migration/V" + version + "__*.sql"))
          .as("V" + version).hasSize(1);
    }
  }

  /** V309 y V310 las usa el camino 2 (copiloto) en su propia rama; esta rama deja el hueco hasta integrar y la
   * limpieza se renumera entonces. El hueco es transitorio: no hay otro hueco desde V304. */
  @Test
  void v311IsTheCleanupAndOnlyV309AndV310AreReservedForTheCopilotBranch() throws IOException {
    var resolver = new PathMatchingResourcePatternResolver();
    assertThat(resolver.getResources("classpath:db/migration/V311__retire_dead_tables_and_columns.sql")).hasSize(1);
    for (String version : new String[] {"312", "313"}) {
      assertThat(resolver.getResources("classpath:db/migration/V" + version + "__*.sql")).as("V" + version).isEmpty();
    }
  }
}
