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
  void evaluationDoubtsMigrationIsRegisteredAsV318() throws IOException {
    Resource[] resources = new PathMatchingResourcePatternResolver()
        .getResources("classpath:db/migration/V318__evaluation_doubts.sql");
    assertThat(resources).hasSize(1);
    assertThat(resources[0].exists()).isTrue();
  }

  /** Tras la cuarta integración con develop (2026-11-21) las 21 migraciones propias pasaron a V307–V327
   * de forma contigua, sobre la cabeza V306 de develop; V328–V329 son del cuaderno (elegir key y tope
   * diario con la key propia), V330 verifica el tool calling por modelo y el SDD 22 del cuaderno suma
   * V331; V332 programa el respaldo junto con el modo, V333 guarda el modelo de la key propia, V334 deja
   * el BYOK solo en su catálogo y V335 marca las llamadas auxiliares de un turno con la key del alumno.
   * Nadie debe crear una versión posterior sin pasar por acá. */
  @Test
  void theMigrationsAreContiguousFromV302ToTheHeadV335() throws IOException {
    var resolver = new PathMatchingResourcePatternResolver();
    for (int version = 302; version <= 335; version++) {
      assertThat(resolver.getResources("classpath:db/migration/V" + version + "__*.sql"))
          .as("V" + version).hasSize(1);
    }
    assertThat(resolver.getResources("classpath:db/migration/V331__notebook_summary_plans_and_pdf.sql")).hasSize(1);
    assertThat(resolver.getResources("classpath:db/migration/V332__pending_fallback.sql")).hasSize(1);
    assertThat(resolver.getResources("classpath:db/migration/V333__notebook_model_preference.sql")).hasSize(1);
    assertThat(resolver.getResources("classpath:db/migration/V334__byok_catalog_only.sql")).hasSize(1);
    assertThat(resolver.getResources("classpath:db/migration/V335__ai_call_log_student_key_turn.sql")).hasSize(1);
    assertThat(resolver.getResources("classpath:db/migration/V336__*.sql")).isEmpty();
  }

  /** V326 es la limpieza de tablas y columnas muertas, V327 la guía base, V328–V329 y V331 el cuaderno,
   * V330 el tool calling verificado, V332 el respaldo programado, V333 el modelo de la key propia y V334
   * el BYOK solo catálogo. */
  @Test
  void v326IsTheCleanupAndTheHeadIsV334() throws IOException {
    var resolver = new PathMatchingResourcePatternResolver();
    assertThat(resolver.getResources("classpath:db/migration/V326__retire_dead_tables_and_columns.sql")).hasSize(1);
    assertThat(resolver.getResources("classpath:db/migration/V327__evaluator_base_guide.sql")).hasSize(1);
    assertThat(resolver.getResources("classpath:db/migration/V334__byok_catalog_only.sql")).hasSize(1);
  }
}
