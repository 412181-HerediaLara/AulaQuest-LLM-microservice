package ar.edu.utn.frc.tup.piv.fakegateway.error;

import java.time.Clock;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Traduce errores del simulador a RFC 7807 con marca de tiempo.
 */
@RestControllerAdvice
public class GatewayExceptionHandler {

    /** Reloj para marcar cada respuesta de error. */
    private final Clock clock;

    /**
     * Crea el manejador.
     *
     * @param clockSource reloj usado para la marca de tiempo
     */
    public GatewayExceptionHandler(Clock clockSource) {
        this.clock = clockSource;
    }

    /**
     * Convierte un {@link GatewayException} en ProblemDetail.
     *
     * @param ex error controlado
     * @return respuesta con el estado del error
     */
    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<ProblemDetail> handle(GatewayException ex) {
        HttpStatus status = ex.getStatus();
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, ex.getMessage());
        problem.setTitle(status.getReasonPhrase());
        problem.setProperty("timestamp", clock.instant());
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }
}
