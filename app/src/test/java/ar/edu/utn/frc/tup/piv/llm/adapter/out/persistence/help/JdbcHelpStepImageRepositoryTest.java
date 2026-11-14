package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Imágenes y detalles de paso contra Postgres real con las migraciones vigentes. */
class JdbcHelpStepImageRepositoryTest {

  private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static HikariDataSource source;
  private static JdbcTemplate jdbc;
  private static JdbcHelpManualRepository manuals;
  private static JdbcHelpStepImageRepository images;

  private final UUID org = UUID.randomUUID();

  @BeforeAll
  static void start() {
    DATABASE.start();
    Flyway.configure()
        .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
    var config = new HikariConfig();
    config.setJdbcUrl(DATABASE.getJdbcUrl());
    config.setUsername(DATABASE.getUsername());
    config.setPassword(DATABASE.getPassword());
    source = new HikariDataSource(config);
    jdbc = new JdbcTemplate(source);
    manuals = new JdbcHelpManualRepository(jdbc);
    images = new JdbcHelpStepImageRepository(jdbc);
  }

  @AfterAll
  static void stop() {
    source.close();
    DATABASE.stop();
  }

  @BeforeEach
  void clean() {
    jdbc.update("DELETE FROM llm.help_manuals");
  }

  private HelpManual manual(HelpScope scope, UUID organization, HelpAudience audience, HelpManualStatus status) {
    return manuals.save(new HelpManual(UUID.randomUUID(), scope, organization, audience, 1, status,
        "manual.zip", 10, 0, 0, new byte[] {1}, null, UUID.randomUUID(), Instant.now(),
        status == HelpManualStatus.ACTIVE ? Instant.now() : null, HelpSourceFormat.PDF, null));
  }

  private static HelpImageContent content(UUID id, String sha) {
    return new HelpImageContent(id, "image/webp", sha, new byte[] {1, 2, 3});
  }

  private static HelpStepImage image(UUID id) {
    return new HelpStepImage(id, "Pantalla", List.of(new HelpHighlightZone(10.5, 20, 30, 40)), 800, 600);
  }

  private static String sha(char c) {
    return String.valueOf(c).repeat(64);
  }

  private int count(String table) {
    return jdbc.queryForObject("SELECT COUNT(*) FROM llm." + table, Integer.class);
  }

  @Test
  void sameImageInTwoStepsStoresOneImageAndTwoDetails() {
    HelpManual manual = manual(HelpScope.PLATFORM, null, HelpAudience.STUDENT, HelpManualStatus.INDEXING);
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();

    images.saveAll(manual.id(),
        List.of(content(first, sha('a')), content(second, sha('a'))),
        List.of(
            new HelpStepDetail("15.20", HelpBlockType.PROCEDIMIENTO, 0, "Abrí **Cursos**", image(first)),
            new HelpStepDetail("15.20", HelpBlockType.PROCEDIMIENTO, 1, null, image(second))));

    assertThat(count("help_manual_images")).isEqualTo(1);
    assertThat(count("help_manual_step_details")).isEqualTo(2);
    List<HelpStepDetail> read = images.findByFeature(manual.id(), "15.20");
    assertThat(read).extracting(HelpStepDetail::stepIndex).containsExactly(0, 1);
    assertThat(read.get(0).richText()).isEqualTo("Abrí **Cursos**");
    assertThat(read.get(0).image().imageId()).isEqualTo(first);
    assertThat(read.get(1).image().imageId()).isEqualTo(first);
    assertThat(read.get(0).image().width()).isEqualTo(800);
    assertThat(read.get(0).image().height()).isEqualTo(600);
    assertThat(read.get(0).image().altText()).isEqualTo("Pantalla");
    assertThat(read.get(0).image().zones()).containsExactly(new HelpHighlightZone(10.5, 20, 30, 40));
  }

  @Test
  void secondSaveWithTheSameHashReusesTheExistingImage() {
    HelpManual manual = manual(HelpScope.PLATFORM, null, HelpAudience.STUDENT, HelpManualStatus.INDEXING);
    UUID existing = UUID.randomUUID();
    UUID retried = UUID.randomUUID();
    images.saveAll(manual.id(), List.of(content(existing, sha('9'))),
        List.of(new HelpStepDetail("6.1", HelpBlockType.PROCEDIMIENTO, 0, null, image(existing))));

    images.saveAll(manual.id(), List.of(content(retried, sha('9'))),
        List.of(new HelpStepDetail("6.2", HelpBlockType.PROCEDIMIENTO, 0, null, image(retried))));

    assertThat(count("help_manual_images")).isEqualTo(1);
    assertThat(count("help_manual_step_details")).isEqualTo(2);
    assertThat(images.findByFeature(manual.id(), "6.2")).singleElement()
        .satisfies(detail -> assertThat(detail.image().imageId()).isEqualTo(existing));
  }

  @Test
  void textOnlyDetailsHaveNoImageAndLocationComesFirst() {
    HelpManual manual = manual(HelpScope.PLATFORM, null, HelpAudience.STUDENT, HelpManualStatus.INDEXING);

    images.saveAll(manual.id(), List.of(), List.of(
        new HelpStepDetail("1.1", HelpBlockType.PROCEDIMIENTO, 0, "**Paso**", null),
        new HelpStepDetail("1.1", HelpBlockType.UBICACION, 0, "**Menú**", null)));

    List<HelpStepDetail> read = images.findByFeature(manual.id(), "1.1");
    assertThat(read).extracting(HelpStepDetail::blockType)
        .containsExactly(HelpBlockType.UBICACION, HelpBlockType.PROCEDIMIENTO);
    assertThat(read).allSatisfy(detail -> assertThat(detail.image()).isNull());
    assertThat(images.findByFeature(manual.id(), "9.9")).isEmpty();
  }

  @Test
  void saveAllToleratesNullsAndSkipsImagesNoStepUses() {
    HelpManual manual = manual(HelpScope.PLATFORM, null, HelpAudience.STUDENT, HelpManualStatus.INDEXING);

    images.saveAll(manual.id(), null, null);
    images.saveAll(manual.id(), List.of(content(UUID.randomUUID(), sha('b'))), List.of());

    assertThat(count("help_manual_images")).isZero();
    assertThat(count("help_manual_step_details")).isZero();
  }

  @Test
  void deletingTheManualCascadesToImagesAndDetails() {
    HelpManual manual = manual(HelpScope.PLATFORM, null, HelpAudience.STUDENT, HelpManualStatus.INDEXING);
    UUID id = UUID.randomUUID();
    images.saveAll(manual.id(), List.of(content(id, sha('c'))),
        List.of(new HelpStepDetail("2.1", HelpBlockType.UBICACION, 0, null, image(id))));
    assertThat(count("help_manual_images")).isEqualTo(1);

    manuals.deleteById(manual.id());

    assertThat(count("help_manual_images")).isZero();
    assertThat(count("help_manual_step_details")).isZero();
  }

  @Test
  void contentIsServedOnlyForTheActiveManualOfTheRequester() {
    HelpManual active = manual(HelpScope.PLATFORM, null, HelpAudience.STUDENT, HelpManualStatus.ACTIVE);
    UUID id = UUID.randomUUID();
    images.saveAll(active.id(), List.of(content(id, sha('d'))),
        List.of(new HelpStepDetail("3.1", HelpBlockType.UBICACION, 0, null, image(id))));

    var found = images.findContent(id, HelpAudience.STUDENT, org).orElseThrow();
    assertThat(found.imageId()).isEqualTo(id);
    assertThat(found.contentType()).isEqualTo("image/webp");
    assertThat(found.sha256()).isEqualTo(sha('d'));
    assertThat(found.bytes()).containsExactly(1, 2, 3);
    assertThat(images.findContent(id, HelpAudience.STUDENT, null)).isPresent();
    assertThat(images.findContent(id, HelpAudience.ADMIN, org)).isEmpty();
    assertThat(images.findContent(UUID.randomUUID(), HelpAudience.STUDENT, org)).isEmpty();
    assertThat(images.findSha256(id, HelpAudience.STUDENT, org)).contains(sha('d'));
    assertThat(images.findSha256(id, HelpAudience.ADMIN, org)).isEmpty();
    assertThat(images.findSha256(UUID.randomUUID(), HelpAudience.STUDENT, org)).isEmpty();
  }

  @Test
  void contentOfAnotherOrganizationOrInactiveManualIsNotServed() {
    HelpManual other = manual(HelpScope.ORGANIZATION, UUID.randomUUID(), HelpAudience.PROFESSOR,
        HelpManualStatus.ACTIVE);
    UUID otherImage = UUID.randomUUID();
    images.saveAll(other.id(), List.of(content(otherImage, sha('e'))),
        List.of(new HelpStepDetail("4.1", HelpBlockType.UBICACION, 0, null, image(otherImage))));
    HelpManual indexing = manual(HelpScope.PLATFORM, null, HelpAudience.ADMIN, HelpManualStatus.INDEXING);
    UUID indexingImage = UUID.randomUUID();
    images.saveAll(indexing.id(), List.of(content(indexingImage, sha('f'))),
        List.of(new HelpStepDetail("4.1", HelpBlockType.UBICACION, 0, null, image(indexingImage))));
    HelpManual failed = manual(HelpScope.ORGANIZATION, org, HelpAudience.ADMIN, HelpManualStatus.FAILED);
    UUID failedImage = UUID.randomUUID();
    images.saveAll(failed.id(), List.of(content(failedImage, sha('1'))),
        List.of(new HelpStepDetail("4.1", HelpBlockType.UBICACION, 0, null, image(failedImage))));

    assertThat(images.findContent(otherImage, HelpAudience.PROFESSOR, org)).isEmpty();
    assertThat(images.findContent(otherImage, HelpAudience.PROFESSOR, null)).isEmpty();
    assertThat(images.findContent(indexingImage, HelpAudience.ADMIN, org)).isEmpty();
    assertThat(images.findContent(failedImage, HelpAudience.ADMIN, org)).isEmpty();
  }

  @Test
  void organizationManualWinsOverPlatformManualForItsOwnImages() {
    HelpManual platform = manual(HelpScope.PLATFORM, null, HelpAudience.PROFESSOR, HelpManualStatus.ACTIVE);
    UUID platformImage = UUID.randomUUID();
    images.saveAll(platform.id(), List.of(content(platformImage, sha('2'))),
        List.of(new HelpStepDetail("5.1", HelpBlockType.UBICACION, 0, null, image(platformImage))));
    HelpManual own = manual(HelpScope.ORGANIZATION, org, HelpAudience.PROFESSOR, HelpManualStatus.ACTIVE);
    UUID ownImage = UUID.randomUUID();
    images.saveAll(own.id(), List.of(content(ownImage, sha('3'))),
        List.of(new HelpStepDetail("5.1", HelpBlockType.UBICACION, 0, null, image(ownImage))));

    assertThat(images.findContent(ownImage, HelpAudience.PROFESSOR, org)).isPresent();
    assertThat(images.findContent(platformImage, HelpAudience.PROFESSOR, org)).isEmpty();
    assertThat(images.findContent(platformImage, HelpAudience.PROFESSOR, UUID.randomUUID())).isPresent();
  }
}
