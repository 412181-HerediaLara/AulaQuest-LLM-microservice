package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RepositorySnapshotTest {

  @Test
  void accessorsReturnUnmodifiableCopies() {
    List<ExtractedPage> pages = new ArrayList<>();
    pages.add(ExtractedPage.deRepositorio(1, "Texto.", "docs/01-intro.md", "sha"));
    List<RepositoryFile> files = new ArrayList<>();
    files.add(new RepositoryFile("docs/01-intro.md", "blob", "text/markdown", 10, null));
    RepositorySnapshot snapshot = new RepositorySnapshot("sha", "url", null, pages, files);

    assertThat(snapshot.pages()).isNotSameAs(pages);
    assertThat(snapshot.files()).isNotSameAs(files);
    assertThatThrownBy(() -> snapshot.pages().add(
        ExtractedPage.deRepositorio(2, "Otro.", "docs/02.md", "sha")))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> snapshot.files().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void nullListsAreExposedAsEmptyLists() {
    RepositorySnapshot snapshot = new RepositorySnapshot("sha", "url", null, null, null);

    assertThat(snapshot.pages()).isEmpty();
    assertThat(snapshot.files()).isEmpty();
  }
}
