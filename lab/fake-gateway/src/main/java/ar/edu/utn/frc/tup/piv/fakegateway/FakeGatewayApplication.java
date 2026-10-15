package ar.edu.utn.frc.tup.piv.fakegateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Arranque del simulador de gateway del laboratorio. Solo para desarrollo
 * local.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class FakeGatewayApplication {

    /**
     * Punto de entrada.
     *
     * @param args argumentos de línea de comandos
     */
    public static void main(String[] args) {
        SpringApplication.run(FakeGatewayApplication.class, args);
    }
}
