package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RepositoryUrlTest {

  @Test
  void parsesARepositoryRoot() {
    RepositoryRef ref = RepositoryUrl.parse("https://github.com/utn-frc/apuntes");

    assertThat(ref.owner()).isEqualTo("utn-frc");
    assertThat(ref.repo()).isEqualTo("apuntes");
    assertThat(ref.ref()).isEqualTo("HEAD");
    assertThat(ref.path()).isEmpty();
  }

  @Test
  void parsesATreeWithSubdirectory() {
    RepositoryRef ref =
        RepositoryUrl.parse("https://github.com/utn-frc/apuntes/tree/main/docs/02-arquitectura");

    assertThat(ref.ref()).isEqualTo("main");
    assertThat(ref.path()).isEqualTo("docs/02-arquitectura");
  }

  @Test
  void buildsTheCanonicalUrl() {
    RepositoryRef ref = new RepositoryRef("utn-frc", "apuntes", "main", "docs/02-arquitectura");

    assertThat(RepositoryUrl.canonical(ref))
        .isEqualTo("https://github.com/utn-frc/apuntes/tree/main/docs/02-arquitectura");
  }

  @Test
  void keepsTheCommitInTheCanonicalUrlWithoutSubdirectory() {
    String sha = "9c1f2ab7e4d3c8b5a6f7e8d9c0b1a2f3e4d5c6b7";
    RepositoryRef ref = new RepositoryRef("utn-frc", "apuntes", sha, null);

    assertThat(RepositoryUrl.canonical(ref))
        .isEqualTo("https://github.com/utn-frc/apuntes/tree/" + sha);
    assertThat(RepositoryUrl.canonical(new RepositoryRef("utn-frc", "apuntes", "HEAD", null)))
        .isEqualTo("https://github.com/utn-frc/apuntes");
  }

  @Test
  void rejectsOtherHostsAndIncompleteUrls() {
    assertThatThrownBy(() -> RepositoryUrl.parse("https://gitlab.com/o/r"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RepositoryUrl.parse("https://github.com/o"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RepositoryUrl.parse("http://github.com/o/r"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> RepositoryUrl.parse("https://github.com/../r"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
