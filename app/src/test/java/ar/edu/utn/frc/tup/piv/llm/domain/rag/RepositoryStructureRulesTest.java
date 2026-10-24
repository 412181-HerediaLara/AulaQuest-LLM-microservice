package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RepositoryStructureRulesTest {

  private final RepositoryStructureRules rules =
      new RepositoryStructureRules(RepositoryLimits.DEFAULTS);

  @Test
  void acceptsAWellFormedUnitTree() {
    RepositorySnapshot snapshot = snapshot(
        "README.md",
        "docs/02-arquitectura/01-capas.md",
        "docs/02-arquitectura/assets/capas-hexagonal.png");

    assertThat(rules.validate(snapshot, Set.of("02-arquitectura"), StructureMode.STRICT).valid())
        .isTrue();
  }

  @Test
  void rejectsAFolderWithSpacesOrAnInventedName() {
    StructureReport report = rules.validate(
        snapshot("docs/pure con papas/01-intro.md"), Set.of("02-arquitectura"), StructureMode.STRICT);

    assertThat(report.valid()).isFalse();
    assertThat(report.issues()).extracting(StructureIssue::code)
        .contains("INVALID_DIRECTORY_NAME");
  }

  @Test
  void rejectsAWellFormedButMeaninglessName() {
    StructureReport report = rules.validate(
        snapshot("docs/02-varios/01-intro.md"), Set.of("02-arquitectura"), StructureMode.STRICT);

    assertThat(report.issues()).extracting(StructureIssue::code).contains("FORBIDDEN_NAME");
  }

  @Test
  void rejectsAPathThatEscapesTheRepository() {
    StructureReport report = rules.validate(
        snapshot("../secreto.md"), Set.of(), StructureMode.STRICT);

    assertThat(report.issues()).extracting(StructureIssue::code).contains("PATH_UNSAFE");
  }

  @Test
  void rejectsAFolderThatDoesNotMatchARealUnit() {
    StructureReport report = rules.validate(
        snapshot("docs/03-otra-cosa/01-intro.md"), Set.of("02-arquitectura"), StructureMode.STRICT);

    assertThat(report.issues()).extracting(StructureIssue::code).contains("UNIT_NOT_FOUND");
  }

  @Test
  void legacyAcceptsMissingNumericPrefixButStillRejectsForbiddenNames() {
    RepositorySnapshot legacy = snapshot("docs/arquitectura/01-intro.md");
    assertThat(rules.validate(legacy, Set.of(), StructureMode.LEGACY).valid()).isTrue();

    StructureReport forbidden = rules.validate(
        snapshot("docs/arquitectura/varios.md"), Set.of(), StructureMode.LEGACY);
    assertThat(forbidden.issues()).extracting(StructureIssue::code).contains("INVALID_FILE_NAME");
  }

  @Test
  void rejectsADepthBeyondTheConfiguredLimit() {
    RepositorySnapshot deep = snapshot("docs/02-arquitectura/a/b/c/01-intro.md");

    assertThat(rules.validate(deep, Set.of(), StructureMode.STRICT).issues())
        .extracting(StructureIssue::code)
        .contains("DEPTH_EXCEEDED");
  }

  @Test
  void rejectsAnEmptyRepository() {
    StructureReport report = rules.validate(
        new RepositorySnapshot("sha", "https://github.com/o/r", null, List.of(), List.of()),
        Set.of(), StructureMode.STRICT);

    assertThat(report.issues()).extracting(StructureIssue::code).contains("EMPTY_REPOSITORY");
  }

  private static RepositorySnapshot snapshot(String... paths) {
    List<RepositoryFile> files = java.util.Arrays.stream(paths)
        .map(path -> new RepositoryFile(path, "blob", "text/markdown", 10, null))
        .toList();
    return new RepositorySnapshot("sha", "https://github.com/o/r", null, List.of(), files);
  }
}
