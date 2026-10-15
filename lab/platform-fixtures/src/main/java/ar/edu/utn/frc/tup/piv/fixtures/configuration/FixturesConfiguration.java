package ar.edu.utn.frc.tup.piv.fixtures.configuration;

import ar.edu.utn.frc.tup.piv.fixtures.adapter.out.jwt.Hs256M2mTokenSigner;
import ar.edu.utn.frc.tup.piv.fixtures.application.model.M2mClient;
import ar.edu.utn.frc.tup.piv.fixtures.application.port.out.CohortCatalogPort;
import ar.edu.utn.frc.tup.piv.fixtures.application.service.CourseCohortService;
import ar.edu.utn.frc.tup.piv.fixtures.application.service.M2mTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Cableado de los casos de uso del simulador. */
@Configuration
@EnableConfigurationProperties(FixturesProperties.class)
public class FixturesConfiguration {

  /**
   * @param catalog puerto de catálogo de cohortes
   * @return servicio de cohortes y membresías
   */
  @Bean
  public CourseCohortService courseCohortService(CohortCatalogPort catalog) {
    return new CourseCohortService(catalog);
  }

  /**
   * @return reloj UTC para iat y exp de los tokens
   */
  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }

  /**
   * @param properties credenciales fixture, secreto y vigencia de tokens
   * @param clock reloj para iat y exp
   * @param objectMapper serializador JSON de Spring
   * @return servicio de emisión M2M local, con tokens HS256 de laboratorio
   */
  @Bean
  public M2mTokenService m2mTokenService(FixturesProperties properties, Clock clock, ObjectMapper objectMapper) {
    List<M2mClient> clients = properties.clients() == null ? List.of() : properties.clients().stream()
        .map(client -> new M2mClient(client.clientId(), client.clientSecret(), client.audience(), client.scopes()))
        .toList();
    return new M2mTokenService(
        clients,
        properties.tokenTtlSeconds(),
        new Hs256M2mTokenSigner(properties.jwtSecret(), objectMapper),
        clock);
  }
}
