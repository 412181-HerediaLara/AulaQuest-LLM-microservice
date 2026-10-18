package ar.edu.utn.frc.tup.piv.fakegateway.config;

import ar.edu.utn.frc.tup.piv.fakegateway.identity.Hs256Jwt;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Beans compartidos del simulador.
 */
@Configuration
public class LabConfiguration {

    /**
     * Reloj del sistema; se separa para poder fijarlo en pruebas.
     *
     * @return reloj UTC
     */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * Codec HS256 con el secreto de laboratorio configurado.
     *
     * @param properties configuración del simulador
     * @param clock reloj para validar exp
     * @return codec JWT
     */
    @Bean
    public Hs256Jwt hs256Jwt(FakeGatewayProperties properties, Clock clock) {
        return new Hs256Jwt(properties.jwtSecret(), clock);
    }
}
