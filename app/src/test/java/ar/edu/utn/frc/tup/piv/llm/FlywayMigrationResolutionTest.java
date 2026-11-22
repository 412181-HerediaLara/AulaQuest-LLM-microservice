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
  void evaluationDoubtsMigrationIsRegisteredAsV316() throws IOException {
    Resource[] resources = new PathMatchingResourcePatternResolver()
        .getResources("classpath:db/migration/V316__evaluation_doubts.sql");
    assertThat(resources).hasSize(1);
    assertThat(resources[0].exists()).isTrue();
  }

  /** Tras la tercera integración con develop (2026-11-21) las 21 migraciones propias pasaron a V305–V325
   * de forma contigua, sobre la cabeza V304 de develop. Nadie debe crear una versión posterior sin pasar por acá. */
  @Test
  void theEvaluatorMigrationsAreContiguousFromV305ToTheHeadV325() throws IOException {
    var resolver = new PathMatchingResourcePatternResolver();
    for (int version = 302; version <= 325; version++) {
      assertThat(resolver.getResources("classpath:db/migration/V" + version + "__*.sql"))
          .as("V" + version).hasSize(1);
    }
    assertThat(resolver.getResources("classpath:db/migration/V326__*.sql")).isEmpty();
  }

  /** V324 es la limpieza de tablas y columnas muertas, y V323 el ensayo con el equipo: la cabeza es V325. */
  @Test
  void v324IsTheCleanupAndTheHeadIsV325() throws IOException {
    var resolver = new PathMatchingResourcePatternResolver();
    assertThat(resolver.getResources("classpath:db/migration/V324__retire_dead_tables_and_columns.sql")).hasSize(1);
    assertThat(resolver.getResources("classpath:db/migration/V325__evaluator_base_guide.sql")).hasSize(1);
  }
}
