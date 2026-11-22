package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogQuery;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Catálogo con las skills privadas del que llama. */
class SkillCatalogOwnSearchTest {
  private final SkillCatalogPort catalog = mock(SkillCatalogPort.class);
  private final SkillCatalogQueryService service = new SkillCatalogQueryService(catalog);
  private final UUID caller = UUID.randomUUID();

  private static CatalogEntry entry(UUID id, String visibility) {
    return new CatalogEntry(id, UUID.randomUUID(), "k" + id, "n", "d", visibility, "AVAILABLE",
        null, 0, List.of(), 2);
  }

  @Test
  void addsTheCallersPrivateSkillsAfterThePublicOnesWithoutRepeats() {
    UUID publicId = UUID.randomUUID();
    UUID ownId = UUID.randomUUID();
    var publicQuery = new CatalogQuery(null, "x", null, null, null, null, "GLOBAL_PUBLIC");
    when(catalog.search(publicQuery)).thenReturn(List.of(entry(publicId, "PUBLIC")));
    var ownQuery = new CatalogQuery(null, "x", null, "PRIVATE", null, caller, "OWN");
    when(catalog.search(ownQuery)).thenReturn(
        List.of(entry(ownId, "PRIVATE"), entry(publicId, "PUBLIC")));

    assertThat(service.searchWithOwn(publicQuery, caller)).extracting(CatalogEntry::skillVersionId)
        .containsExactly(publicId, ownId);
  }

  @Test
  void skipsTheOwnSearchWhenTheFilterExcludesThem() {
    var onlyPublic = new CatalogQuery(null, null, null, "PUBLIC", null, null, "GLOBAL_PUBLIC");
    when(catalog.search(any())).thenReturn(List.of());
    service.searchWithOwn(onlyPublic, caller);
    var otherAuthor = new CatalogQuery(null, null, null, null, null, UUID.randomUUID(),
        "GLOBAL_PUBLIC");
    service.searchWithOwn(otherAuthor, caller);

    verify(catalog, never()).search(new CatalogQuery(null, null, null, "PRIVATE", null, caller, "OWN"));
  }
}
