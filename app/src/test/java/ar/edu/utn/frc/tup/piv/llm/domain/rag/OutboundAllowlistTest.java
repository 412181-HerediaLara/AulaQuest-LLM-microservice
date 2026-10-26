package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutboundAllowlistTest {

  @Test
  void admitsAHostOfTheAllowlistEvenIfItIsNotPublic() {
    assertThat(
            OutboundAllowlist.require(
                "http://100.64.0.5:3900/course-materials/cohorts/x/f.pdf?sig=1",
                List.of("100.64.0.5:3900")))
        .hasHost("100.64.0.5");
  }

  @Test
  void admitsAnAllowlistedHostWithoutPort() {
    assertThat(OutboundAllowlist.require("http://100.64.0.5/x", List.of("100.64.0.5")))
        .hasHost("100.64.0.5");
  }

  @Test
  void ignoresNullEntriesInTheAllowlist() {
    assertThat(
            OutboundAllowlist.require(
                "http://100.64.0.5/x", Arrays.asList(null, "100.64.0.5")))
        .hasHost("100.64.0.5");
  }

  @Test
  void aHostOutsideTheAllowlistFallsBackToPublicOnly() {
    assertThatThrownBy(
            () -> OutboundAllowlist.require("http://100.64.0.9/x", List.of("100.64.0.5")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void anEmptyAllowlistKeepsThePublicOnlyPolicy() {
    assertThatThrownBy(() -> OutboundAllowlist.require("http://127.0.0.1:9000/x", List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theAllowlistStillAdmitsAPublicDestination() {
    assertThat(
            OutboundAllowlist.require(
                "https://www.utn.edu.ar/material.pdf", List.of("otro-host")))
        .hasToString("https://www.utn.edu.ar/material.pdf");
  }

  @Test
  void rejectsNonHttpSchemes() {
    assertThatThrownBy(() -> OutboundAllowlist.require("file:///etc/passwd", List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsAUrlWithoutHost() {
    assertThatThrownBy(() -> OutboundAllowlist.require("http:///sin-host", List.of("x")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void trustsTheAllowlistSoItDoesNotResolveTheHost() {
    // Un host de la allowlist que no resuelve por DNS igual se admite: es el
    // almacenamiento compartido, no un destino arbitrario.
    assertThat(
            OutboundAllowlist.require(
                "http://almacenamiento-fixture.invalid/f.pdf", List.of("almacenamiento-fixture.invalid")))
        .hasHost("almacenamiento-fixture.invalid");
  }
}
