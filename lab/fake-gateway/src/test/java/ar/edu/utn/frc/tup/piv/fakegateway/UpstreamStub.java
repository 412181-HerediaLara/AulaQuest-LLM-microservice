package ar.edu.utn.frc.tup.piv.fakegateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Upstream de prueba basado en el servidor HTTP del JDK. Guarda la última petición recibida.
 */
public final class UpstreamStub implements AutoCloseable {

    private final HttpServer server;
    private final AtomicReference<Recorded> last = new AtomicReference<>();

    /**
     * Arranca el stub en un puerto libre de loopback.
     *
     * @throws IOException si no se puede abrir el socket
     */
    public UpstreamStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            last.set(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders(), new String(body, StandardCharsets.UTF_8)));
            byte[] reply = "upstream-ok".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, reply.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(reply);
            }
        });
        server.start();
    }

    /**
     * URL base del stub.
     *
     * @return URL http://127.0.0.1:puerto
     */
    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /**
     * Última petición recibida.
     *
     * @return registro de la petición, o null si no llegó ninguna
     */
    public Recorded last() {
        return last.get();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /**
     * Petición registrada por el stub.
     *
     * @param method verbo HTTP
     * @param target path y query recibidos
     * @param headers cabeceras recibidas (case-insensitive)
     * @param body cuerpo recibido en UTF-8
     */
    public record Recorded(String method, String target, com.sun.net.httpserver.Headers headers, String body) {

        /**
         * Valor de una cabecera o null.
         *
         * @param name nombre de la cabecera
         * @return primer valor o null
         */
        public String header(String name) {
            return headers.getFirst(name);
        }
    }
}
