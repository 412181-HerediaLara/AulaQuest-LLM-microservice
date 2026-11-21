package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits.Overrides;
import org.junit.jupiter.api.Test;

/** Topes de archivos del cuaderno: positivos, el docente pisa el default
 * campo por campo y nunca pasa los techos. */
class NotebookFileLimitsTest {
  private static final NotebookFileLimits DEFAULTS = new NotebookFileLimits(20 * NotebookFileLimits.BYTES_PER_MB, 10);

  @Test
  void eachOverrideReplacesOnlyItsOwnDefault() {
    assertThat(DEFAULTS.overriddenBy(null)).isSameAs(DEFAULTS);
    assertThat(DEFAULTS.overriddenBy(new Overrides(null, null))).isEqualTo(DEFAULTS);
    assertThat(DEFAULTS.overriddenBy(new Overrides(5 * NotebookFileLimits.BYTES_PER_MB, null)))
        .isEqualTo(new NotebookFileLimits(5 * NotebookFileLimits.BYTES_PER_MB, 10));
    assertThat(DEFAULTS.overriddenBy(new Overrides(null, 3)))
        .isEqualTo(new NotebookFileLimits(20 * NotebookFileLimits.BYTES_PER_MB, 3));
  }

  @Test
  void theCeilingAdmitsUpToItselfAndLeavesNullsAlone() {
    assertThat(DEFAULTS.admits(new Overrides(null, null))).isTrue();
    assertThat(DEFAULTS.admits(new Overrides(20 * NotebookFileLimits.BYTES_PER_MB, 10))).isTrue();
    assertThat(DEFAULTS.admits(new Overrides(20 * NotebookFileLimits.BYTES_PER_MB + 1, null))).isFalse();
    assertThat(DEFAULTS.admits(new Overrides(null, 11))).isFalse();
  }

  @Test
  void linksAndNotesHaveTheirOwnDefaultOverrideAndCeiling() {
    assertThat(DEFAULTS.maxLinksAndNotes()).isEqualTo(NotebookFileLimits.DEFAULT_LINKS_AND_NOTES);
    assertThat(DEFAULTS.overriddenBy(new Overrides(null, null, 4)))
        .isEqualTo(new NotebookFileLimits(20 * NotebookFileLimits.BYTES_PER_MB, 10, 4));
    assertThat(DEFAULTS.admits(new Overrides(null, null, 10))).isTrue();
    assertThat(DEFAULTS.admits(new Overrides(null, null, 11))).isFalse();
    assertThat(DEFAULTS.withMaxFileBytes(1)).isEqualTo(new NotebookFileLimits(1, 10, 10));
    assertThatThrownBy(() -> new NotebookFileLimits(1, 1, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Overrides(null, null, 0)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theSizeIsShownInWholeMegabytes() {
    assertThat(DEFAULTS.maxFileMb()).isEqualTo(20);
    assertThat(new NotebookFileLimits(NotebookFileLimits.BYTES_PER_MB + 1, 1).maxFileMb()).isEqualTo(1);
  }

  @Test
  void zeroOrNegativeLimitsAreRejected() {
    assertThatThrownBy(() -> new NotebookFileLimits(0, 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookFileLimits(1, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Overrides(0L, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Overrides(null, -1)).isInstanceOf(IllegalArgumentException.class);
  }
}
