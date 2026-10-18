package ar.edu.utn.frc.tup.piv.fixtures.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.fixtures.adapter.out.jwt.Hs256M2mTokenSigner;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.ForbiddenRequestException;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.InvalidClientException;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.InvalidRequestException;
import ar.edu.utn.frc.tup.piv.fixtures.application.model.M2mClient;
import ar.edu.utn.frc.tup.piv.fixtures.application.model.M2mTokenCommand;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class M2mTokenServiceTest {

  private static final String CLIENT = "llm-service";
  private static final String SECRET = "secreto-fixture";
  private static final String SECRET_KEY = "lab-only-not-a-real-secret-0123456789";
  private static final Instant NOW = Instant.parse("2026-10-10T12:00:00Z");

  private final M2mTokenService service = new M2mTokenService(
      List.of(new M2mClient(CLIENT, SECRET, "course-service", List.of("course.enrollment.read")),
          new M2mClient("chat-service", "otro", "llm-service", List.of("moderation:decide"))),
      120L,
      new Hs256M2mTokenSigner(SECRET_KEY, new ObjectMapper()),
      Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void emiteJwtHs256ConVigenciaYScopeConcedido() {
    var issued = service.issue(command(CLIENT, SECRET, "course.enrollment.read", "course-service"));

    assertThat(issued.accessToken()).matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    assertThat(issued.tokenType()).isEqualTo("Bearer");
    assertThat(issued.expiresIn()).isEqualTo(120L);
    assertThat(issued.scope()).isEqualTo("course.enrollment.read");
  }

  @Test
  void dosEmisionesProducenTokensDistintos() {
    String first = service.issue(command(CLIENT, SECRET, "course.enrollment.read", "course-service")).accessToken();
    String second = service.issue(command(CLIENT, SECRET, "course.enrollment.read", "course-service")).accessToken();

    assertThat(first).isNotEqualTo(second);
  }

  @Test
  void scopesMultiplesSeNormalizanYDebenEstarTodosAsignados() {
    var issued = service.issue(command(CLIENT, SECRET, "  course.enrollment.read ", "course-service"));

    assertThat(issued.scope()).isEqualTo("course.enrollment.read");
    assertThatThrownBy(() -> service.issue(command(CLIENT, SECRET, "course.enrollment.read llm.x", "course-service")))
        .isInstanceOf(ForbiddenRequestException.class);
  }

  @Test
  void rechazaCamposVaciosAntesDeValidarCredenciales() {
    assertThatThrownBy(() -> service.issue(new M2mTokenCommand(null, SECRET, "client_credentials", "course.enrollment.read", "course-service")))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.issue(new M2mTokenCommand(CLIENT, "  ", "client_credentials", "course.enrollment.read", "course-service")))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.issue(new M2mTokenCommand(CLIENT, SECRET, "", "course.enrollment.read", "course-service")))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.issue(new M2mTokenCommand(CLIENT, SECRET, "client_credentials", null, "course-service")))
        .isInstanceOf(InvalidRequestException.class);
    assertThatThrownBy(() -> service.issue(new M2mTokenCommand(CLIENT, SECRET, "client_credentials", "course.enrollment.read", " ")))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void grantNoSoportadoEsSolicitudInvalida() {
    assertThatThrownBy(() -> service.issue(new M2mTokenCommand(CLIENT, SECRET, "password", "course.enrollment.read", "course-service")))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void clienteDesconocidoOSecretoErradoDevuelveCredencialesInvalidas() {
    assertThatThrownBy(() -> service.issue(command("otro", SECRET, "course.enrollment.read", "course-service")))
        .isInstanceOf(InvalidClientException.class);
    assertThatThrownBy(() -> service.issue(command(CLIENT, "mal", "course.enrollment.read", "course-service")))
        .isInstanceOf(InvalidClientException.class);
  }

  @Test
  void audienciaNoAsignadaAlClienteEsProhibida() {
    assertThatThrownBy(() -> service.issue(command(CLIENT, SECRET, "course.enrollment.read", "llm-service")))
        .isInstanceOf(ForbiddenRequestException.class);
  }

  @Test
  void scopeNoAsignadoAlClienteEsProhibido() {
    assertThatThrownBy(() -> service.issue(command(CLIENT, SECRET, "course.write", "course-service")))
        .isInstanceOf(ForbiddenRequestException.class);
    assertThatThrownBy(() -> service.issue(command("chat-service", "otro", "course.enrollment.read", "llm-service")))
        .isInstanceOf(ForbiddenRequestException.class);
  }

  private static M2mTokenCommand command(String clientId, String secret, String scope, String audience) {
    return new M2mTokenCommand(clientId, secret, "client_credentials", scope, audience);
  }

  @Test
  void unMismoClientePuedeTenerUnaEntradaPorAudiencia() {
    var multi = new M2mTokenService(
        List.of(new M2mClient(CLIENT, SECRET, "course-service", List.of("course.enrollment.read")),
            new M2mClient(CLIENT, SECRET, "challenge-service", List.of("challenge.catalog.read"))),
        120L,
        new Hs256M2mTokenSigner(SECRET_KEY, new ObjectMapper()),
        Clock.fixed(NOW, ZoneOffset.UTC));

    assertThat(multi.issue(command(CLIENT, SECRET, "challenge.catalog.read", "challenge-service")).scope())
        .isEqualTo("challenge.catalog.read");
    assertThat(multi.issue(command(CLIENT, SECRET, "course.enrollment.read", "course-service")).scope())
        .isEqualTo("course.enrollment.read");
    assertThatThrownBy(() -> multi.issue(command(CLIENT, SECRET, "course.enrollment.read", "challenge-service")))
        .isInstanceOf(ForbiddenRequestException.class);
    assertThatThrownBy(() -> multi.issue(command(CLIENT, SECRET, "challenge.catalog.read", "otra-audiencia")))
        .isInstanceOf(ForbiddenRequestException.class);
    assertThatThrownBy(() -> multi.issue(command(CLIENT, "mala", "challenge.catalog.read", "challenge-service")))
        .isInstanceOf(InvalidClientException.class);
  }
}
