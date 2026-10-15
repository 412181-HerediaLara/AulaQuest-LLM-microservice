package ar.edu.utn.frc.tup.piv.fakegateway.error;

import org.springframework.http.HttpStatus;

/**
 * Error controlado del simulador; se traduce a RFC 7807 (ProblemDetail).
 */
public class GatewayException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Estado HTTP de la respuesta. */
    private final transient HttpStatus status;

    /**
     * Crea el error.
     *
     * @param httpStatus estado HTTP a devolver
     * @param detail descripción segura para el cliente (sin secretos ni
     *     stacktraces)
     */
    public GatewayException(HttpStatus httpStatus, String detail) {
        this(httpStatus, detail, null);
    }

    /**
     * Crea el error conservando la causa original.
     *
     * @param httpStatus estado HTTP a devolver
     * @param detail descripción segura para el cliente
     * @param cause excepción original, o null
     */
    public GatewayException(HttpStatus httpStatus, String detail, Throwable cause) {
        super(detail, cause);
        this.status = httpStatus;
    }

    /**
     * Estado HTTP asociado.
     *
     * @return el estado
     */
    public HttpStatus getStatus() {
        return status;
    }
}
