package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RepositoryRefTest {

  @Test
  void normalizesSlashesAndKeepsThePathRelative() {
    RepositoryRef ref = new RepositoryRef("utn-frc", "apuntes", "main", "/docs/02-arquitectura/");

    assertThat(ref.owner()).isEqualTo("utn-frc");
    assertThat(ref.repo()).isEqualTo("apuntes");
    assertThat(ref.ref()).isEqualTo("main");
    assertThat(ref.path()).isEqualTo("docs/02-arquitectura");
    assertThat(ref.hasPath()).isTrue();
  }

  @Test
  void acceptsAnEmptyPathForTheWholeRepository() {
    RepositoryRef ref = new RepositoryRef("utn-frc", "apuntes", "main", null);

    assertThat(ref.path()).isEmpty();
    assertThat(ref.hasPath()).isFalse();
  }

  @Test
  void rejectsUnsafeSegmentsAndRefs() {
    assertThatThrownBy(() -> new RepositoryRef("utn frc", "apuntes", "main", ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RepositoryRef("utn-frc", "apuntes", "main?x=1", ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RepositoryRef("utn-frc", "apuntes", "..", ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RepositoryRef("utn-frc", "apuntes", "/main", ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RepositoryRef("..", "apuntes", "main", ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RepositoryRef("utn-frc", "apuntes", "main", "../secreto"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RepositoryRef("utn-frc", "apuntes", "main", "docs\\secreto"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsBlankOwnerRepoOrRef() {
    assertThatThrownBy(() -> new RepositoryRef(" ", "apuntes", "main", ""))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("owner");
    assertThatThrownBy(() -> new RepositoryRef("utn-frc", "", "main", ""))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("repo");
    assertThatThrownBy(() -> new RepositoryRef("utn-frc", "apuntes", null, ""))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
