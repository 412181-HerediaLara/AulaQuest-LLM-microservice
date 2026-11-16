package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class HelpZonesTest {

  @Test
  void noTitleMeansNoZones() {
    assertThat(HelpZones.parse(null)).contains(List.of());
    assertThat(HelpZones.parse("  ")).contains(List.of());
  }

  @Test
  void readsOneZone() {
    assertThat(HelpZones.parse("zona: 20.5 49.4 18.6 8.6"))
        .contains(List.of(new HelpHighlightZone(20.5, 49.4, 18.6, 8.6)));
  }

  @Test
  void readsSeveralZonesWithCommaDecimalsAndLooseSpacing() {
    Optional<List<HelpHighlightZone>> zones = HelpZones.parse(" Zona:  76,3  50.6 12.5 6.2 ;20.5 57.6 10.9 6.2 ");

    assertThat(zones).contains(List.of(new HelpHighlightZone(76.3, 50.6, 12.5, 6.2),
        new HelpHighlightZone(20.5, 57.6, 10.9, 6.2)));
  }

  @Test
  void keepsOneDecimalAtMost() {
    assertThat(HelpZones.parse("zona: 10.26 20.04 5.55 5.0"))
        .contains(List.of(new HelpHighlightZone(10.3, 20.0, 5.6, 5.0)));
  }

  @Test
  void allowsTheRoundingToleranceAtTheEdge() {
    assertThat(HelpZones.parse("zona: 80 90 20.5 10.5")).isPresent();
    assertThat(HelpZones.parse("zona: 0 0 100 100")).isPresent();
  }

  @Test
  void rejectsAZoneThatLeavesTheImage() {
    assertThat(HelpZones.parse("zona: 80 90 20.6 5")).isEmpty();
    assertThat(HelpZones.parse("zona: 80 90 5 10.6")).isEmpty();
    assertThat(HelpZones.parse("zona: 101 0 1 1")).isEmpty();
    assertThat(HelpZones.parse("zona: 0 101 1 1")).isEmpty();
  }

  @Test
  void rejectsEmptyOrOversizedWidthAndHeight() {
    assertThat(HelpZones.parse("zona: 10 10 0 5")).isEmpty();
    assertThat(HelpZones.parse("zona: 10 10 5 0")).isEmpty();
    assertThat(HelpZones.parse("zona: 10 10 0.04 5")).isEmpty();
    assertThat(HelpZones.parse("zona: 0 0 100.1 5")).isEmpty();
  }

  @Test
  void rejectsBadFormats() {
    assertThat(HelpZones.parse("area: 1 2 3 4")).isEmpty();
    assertThat(HelpZones.parse("zona:")).isEmpty();
    assertThat(HelpZones.parse("zona: 1 2 3")).isEmpty();
    assertThat(HelpZones.parse("zona: 1 2 3 4 5")).isEmpty();
    assertThat(HelpZones.parse("zona: 1 2 tres 4")).isEmpty();
    assertThat(HelpZones.parse("zona: -1 2 3 4")).isEmpty();
    assertThat(HelpZones.parse("zona: 1 2 3 4;")).isEmpty();
  }

  @Test
  void allowsUpToSixZones() {
    String six = "zona: " + String.join("; ", java.util.Collections.nCopies(HelpZones.MAX_ZONES, "1 1 5 5"));
    String seven = six + "; 1 1 5 5";

    assertThat(HelpZones.parse(six)).hasValueSatisfying(zones -> assertThat(zones).hasSize(HelpZones.MAX_ZONES));
    assertThat(HelpZones.parse(seven)).isEmpty();
  }
}
