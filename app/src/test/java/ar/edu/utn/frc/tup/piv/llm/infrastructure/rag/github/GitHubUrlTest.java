package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import org.junit.jupiter.api.Test;

class GitHubUrlTest {

  @Test
  void parsesARepositoryRoot() {
    RepositoryRef ref = GitHubUrl.parse("https://github.com/utn-frc/apuntes");

    assertThat(ref.owner()).isEqualTo("utn-frc");
    assertThat(ref.repo()).isEqualTo("apuntes");
    assertThat(ref.ref()).isEqualTo("HEAD");
    assertThat(ref.path()).isEmpty();
  }

  @Test
  void parsesATreeWithSubdirectory() {
    RepositoryRef ref =
        GitHubUrl.parse("https://github.com/utn-frc/apuntes/tree/main/docs/02-arquitectura");

    assertThat(ref.ref()).isEqualTo("main");
    assertThat(ref.path()).isEqualTo("docs/02-arquitectura");
  }

  @Test
  void buildsTheCanonicalUrl() {
    RepositoryRef ref = new RepositoryRef("utn-frc", "apuntes", "main", "docs/02-arquitectura");

    assertThat(GitHubUrl.canonical(ref))
        .isEqualTo("https://github.com/utn-frc/apuntes/tree/main/docs/02-arquitectura");
  }

  @Test
  void rejectsOtherHostsAndIncompleteUrls() {
    assertThatThrownBy(() -> GitHubUrl.parse("https://gitlab.com/o/r"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> GitHubUrl.parse("https://github.com/o"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> GitHubUrl.parse("http://github.com/o/r"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> GitHubUrl.parse("https://github.com/../r"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
