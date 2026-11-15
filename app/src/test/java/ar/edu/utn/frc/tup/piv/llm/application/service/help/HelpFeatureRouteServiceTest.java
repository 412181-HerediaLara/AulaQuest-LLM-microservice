package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidRouteException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelpFeatureRouteServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final HelpAudience AUD = HelpAudience.ADMIN;

  private HelpFeatureRoutePort routes;
  private HelpManualRepositoryPort manuals;
  private HelpManualChunkRepositoryPort chunks;
  private HelpFeatureRouteService service;

  @BeforeEach
  void setUp() {
    routes = mock(HelpFeatureRoutePort.class);
    manuals = mock(HelpManualRepositoryPort.class);
    chunks = mock(HelpManualChunkRepositoryPort.class);
    service = new HelpFeatureRouteService(routes, manuals, chunks);
    when(manuals.findActiveSummary(AUD, null)).thenReturn(Optional.of(new HelpManual(
        UUID.randomUUID(), HelpScope.PLATFORM, null, AUD, 3, HelpManualStatus.ACTIVE, "m.pdf", 1, 1, 1,
        new byte[0], null, USER, Instant.now(), Instant.now(), HelpSourceFormat.PDF, null)));
    when(chunks.listFeatures(AUD, null, null)).thenReturn(List.of(
        new HelpFeatureRef(12, "Monitoreo", "12.3", "Revisar las alertas"),
        new HelpFeatureRef(12, "Monitoreo", "12.4", "Enviar una alerta")));
  }

  @Test
  void staleVersionCannotWriteOrDelete() {
    assertThatThrownBy(() -> service.save(AUD, List.of(new HelpFeatureRouteService.Entry("12.3", "/x")), USER, 2))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException.class);
    assertThatThrownBy(() -> service.delete(AUD, "12.3", 2))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException.class);
    verify(routes, never()).upsertAll(any(), any(), any());
  }

  @Test
  void orphanCanBeDeletedWithoutAnActiveManual() {
    when(manuals.findActiveSummary(AUD, null)).thenReturn(Optional.empty());
    when(routes.delete(AUD, "guia vieja")).thenReturn(1);
    service.deleteByTitle(AUD, "Guía vieja");
    verify(routes).delete(AUD, "guia vieja");
  }

  @Test
  void deletingATitleWithoutAStoredRouteIsNotFound() {
    when(routes.delete(AUD, "no existe")).thenReturn(0);

    assertThatThrownBy(() -> service.deleteByTitle(AUD, "No existe"))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureNotFoundException.class);
  }

  @Test
  void listShowsGuidesWithAndWithoutRouteAndOrphans() {
    when(routes.findAll(AUD)).thenReturn(List.of(
        new HelpFeatureRoutePort.Stored("revisar las alertas", "Revisar las alertas", "12.3", "/admin/alerts"),
        new HelpFeatureRoutePort.Stored("guia vieja", "Guía vieja", "9.9", "/admin/viejo")));

    var listing = service.list(AUD);

    assertThat(listing.manualVersion()).isEqualTo(3);
    assertThat(listing.items()).extracting(HelpFeatureRouteService.Item::route).containsExactly("/admin/alerts", null);
    assertThat(listing.orphans()).containsExactly(new HelpFeatureRouteService.Orphan("Guía vieja", "/admin/viejo"));
  }

  @Test
  void eachTableIsPagedOnTheServerWithItsOwnPageData() {
    when(routes.findAll(AUD)).thenReturn(List.of(
        new HelpFeatureRoutePort.Stored("a vieja", "A vieja", "9.1", "/a"),
        new HelpFeatureRoutePort.Stored("b vieja", "B vieja", "9.2", "/b"),
        new HelpFeatureRoutePort.Stored("c vieja", "C vieja", "9.3", "/c")));

    var first = service.list(AUD, new HelpFeatureRouteService.Paging(0, 1), new HelpFeatureRouteService.Paging(1, 2));

    assertThat(first.items()).extracting(HelpFeatureRouteService.Item::featureNumber).containsExactly("12.3");
    assertThat(first.itemsPage()).isEqualTo(new HelpFeatureRouteService.PageInfo(0, 1, 2, 2));
    assertThat(first.orphans()).extracting(HelpFeatureRouteService.Orphan::route).containsExactly("/c");
    assertThat(first.orphansPage()).isEqualTo(new HelpFeatureRouteService.PageInfo(1, 2, 3, 2));
  }

  @Test
  void aPagePastTheEndIsEmptyAndNoPagingReturnsEverythingWithoutPageData() {
    var past = service.list(AUD, new HelpFeatureRouteService.Paging(5, 10), null);
    var all = service.list(AUD);

    assertThat(past.items()).isEmpty();
    assertThat(past.itemsPage()).isEqualTo(new HelpFeatureRouteService.PageInfo(5, 10, 2, 1));
    assertThat(past.orphansPage()).isNull();
    assertThat(all.items()).hasSize(2);
    assertThat(all.itemsPage()).isNull();
  }

  @Test
  void withoutAnActiveManualEveryOperationIsNotFound() {
    when(manuals.findActiveSummary(AUD, null)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.list(AUD)).isInstanceOf(HelpManualNotFoundException.class);
    assertThatThrownBy(() -> service.save(AUD, List.of(), USER, 3)).isInstanceOf(HelpManualNotFoundException.class);
    assertThatThrownBy(() -> service.delete(AUD, "12.3", 3)).isInstanceOf(HelpManualNotFoundException.class);
  }

  @Test
  void saveUpsertsByTitleAndEmptyRouteDeletes() {
    var listing = service.save(AUD, List.of(
        new HelpFeatureRouteService.Entry("12.3", "/admin/alerts"),
        new HelpFeatureRouteService.Entry("12.4", null)), USER, 3);

    verify(routes).upsertAll(AUD, List.of(new HelpFeatureRoutePort.Stored(
        "revisar las alertas", "Revisar las alertas", "12.3", "/admin/alerts")), USER);
    verify(routes).delete(AUD, "enviar una alerta");
    assertThat(listing.items()).hasSize(2);
  }

  @Test
  void aBlankRouteAlsoDeletes() {
    service.save(AUD, List.of(new HelpFeatureRouteService.Entry("12.3", "  ")), USER, 3);

    verify(routes).delete(AUD, "revisar las alertas");
  }

  @Test
  void unknownNumbersAreRejectedAndNothingIsSaved() {
    assertThatThrownBy(() -> service.save(AUD, List.of(
        new HelpFeatureRouteService.Entry("12.3", "/admin/alerts"),
        new HelpFeatureRouteService.Entry("99.9", "/x")), USER, 3))
        .isInstanceOf(HelpInvalidRouteException.class).hasMessageContaining("99.9");
    verify(routes, never()).upsertAll(any(), any(), any());
  }

  @Test
  void anInvalidRouteIsRejectedAndNothingIsSaved() {
    assertThatThrownBy(() -> service.save(AUD, List.of(
        new HelpFeatureRouteService.Entry("12.3", "http://evil")), USER, 3))
        .isInstanceOf(HelpInvalidRouteException.class);
    verify(routes, never()).upsertAll(any(), any(), any());
  }

  @Test
  void repeatedNumbersAndRepeatedTitlesAreRejected() {
    assertThatThrownBy(() -> service.save(AUD, List.of(
        new HelpFeatureRouteService.Entry("12.3", "/a"),
        new HelpFeatureRouteService.Entry("12.3", "/b")), USER, 3))
        .isInstanceOf(HelpInvalidRouteException.class).hasMessageContaining("repetida");

    when(chunks.listFeatures(AUD, null, null)).thenReturn(List.of(
        new HelpFeatureRef(12, "M", "12.3", "Mismo título"), new HelpFeatureRef(12, "M", "12.4", "mismo titulo")));
    assertThatThrownBy(() -> service.save(AUD, List.of(
        new HelpFeatureRouteService.Entry("12.3", "/a"),
        new HelpFeatureRouteService.Entry("12.4", "/b")), USER, 3))
        .isInstanceOf(HelpInvalidRouteException.class).hasMessageContaining("Título repetido");
    verify(routes, never()).upsertAll(any(), any(), any());
  }

  @Test
  void aLegacyManualWithRepeatedTitlesStillAcceptsRoutesForOtherGuides() {
    when(chunks.listFeatures(AUD, null, null)).thenReturn(List.of(
        new HelpFeatureRef(12, "M", "12.3", "Mismo título"), new HelpFeatureRef(12, "M", "12.4", "mismo titulo"),
        new HelpFeatureRef(12, "M", "12.5", "Otra guía")));

    service.save(AUD, List.of(new HelpFeatureRouteService.Entry("12.5", "/admin/otra")), USER, 3);

    verify(routes).upsertAll(AUD, List.of(new HelpFeatureRoutePort.Stored(
        "otra guia", "Otra guía", "12.5", "/admin/otra")), USER);
    assertThatThrownBy(() -> service.save(AUD, List.of(
        new HelpFeatureRouteService.Entry("12.3", "/a")), USER, 3))
        .isInstanceOf(HelpInvalidRouteException.class).hasMessageContaining("Título repetido");
  }

  @Test
  void deleteResolvesTheTitleOfTheNumber() {
    service.delete(AUD, "12.4", 3);

    verify(routes).delete(AUD, "enviar una alerta");
    assertThatThrownBy(() -> service.delete(AUD, "99.9", 3)).isInstanceOf(HelpFeatureNotFoundException.class);
  }
}
