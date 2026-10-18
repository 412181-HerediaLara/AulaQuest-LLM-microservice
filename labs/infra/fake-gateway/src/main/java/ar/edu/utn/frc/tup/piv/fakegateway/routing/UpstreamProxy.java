package ar.edu.utn.frc.tup.piv.fakegateway.routing;

import ar.edu.utn.frc.tup.piv.fakegateway.config.FakeGatewayProperties;
import ar.edu.utn.frc.tup.piv.fakegateway.error.GatewayException;
import ar.edu.utn.frc.tup.piv.fakegateway.identity.Caller;
import ar.edu.utn.frc.tup.piv.fakegateway.identity.ServiceCaller;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Reenvía la petición al upstream configurado, con la identidad derivada del
 * llamante validado.
 */
@Component
public final class UpstreamProxy {

    /** Tiempo máximo para abrir la conexión. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

    /** Cliente HTTP compartido. */
    private final HttpClient client;
    /** Tiempo máximo de espera del upstream. */
    private final Duration requestTimeout;

    /**
     * Crea el proxy.
     *
     * @param properties configuración con el timeout de upstream
     */
    public UpstreamProxy(FakeGatewayProperties properties) {
        this.requestTimeout = properties.upstreamTimeout();
        this.client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Reenvía la petición al upstream y devuelve su respuesta.
     * @param request petición entrante
     * @param response respuesta a completar
     * @param route ruta que coincidió
     * @param caller llamante validado; vacío en rutas públicas
     * @throws IOException si falla la E/S con el cliente
     */
    public void forward(HttpServletRequest request, HttpServletResponse response,
                        FakeGatewayProperties.Route route, Optional<Caller> caller) throws IOException {
        if (route.upstream() == null || route.upstream().isBlank()) {
            throw new GatewayException(HttpStatus.SERVICE_UNAVAILABLE, "Destino '" + route.name() + "' no configurado");
        }
        String requestId = TraceContext.requestIdFor(request.getHeader(TraceContext.REQUEST_ID));
        String traceparent = TraceContext.traceparentFor(request.getHeader(TraceContext.TRACEPARENT));
        boolean forwardAuthorization = caller.orElse(null) instanceof ServiceCaller;

        HttpRequest.Builder builder = HttpRequest.newBuilder(targetUri(request, route))
                .timeout(requestTimeout)
                .header(TraceContext.REQUEST_ID, requestId)
                .header(TraceContext.TRACEPARENT, traceparent);
        copyRequestHeaders(request, builder, forwardAuthorization);
        HeaderPolicy.identityHeaders(caller).forEach(builder::header);

        byte[] body = request.getInputStream().readAllBytes();
        builder.method(request.getMethod(), body.length == 0
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body));

        HttpResponse<byte[]> upstream = send(builder.build());
        response.setStatus(upstream.statusCode());
        copyResponseHeaders(upstream, response);
        response.setHeader(TraceContext.REQUEST_ID, requestId);
        response.setHeader(TraceContext.TRACEPARENT, traceparent);
        response.getOutputStream().write(upstream.body());
    }

    private static URI targetUri(HttpServletRequest request, FakeGatewayProperties.Route route) {
        String query = request.getQueryString();
        String path = request.getRequestURI() + (query == null ? "" : "?" + query);
        return URI.create(route.upstream() + path);
    }

    private static void copyRequestHeaders(HttpServletRequest request, HttpRequest.Builder builder, boolean forwardAuthorization) {
        for (String name : Collections.list(request.getHeaderNames())) {
            if (!HeaderPolicy.forwardRequestHeader(name, forwardAuthorization)) {
                continue;
            }
            for (String value : Collections.list(request.getHeaders(name))) {
                builder.header(name, value);
            }
        }
    }

    private static void copyResponseHeaders(HttpResponse<byte[]> upstream, HttpServletResponse response) {
        for (Map.Entry<String, List<String>> header : upstream.headers().map().entrySet()) {
            if (!HeaderPolicy.forwardResponseHeader(header.getKey())) {
                continue;
            }
            header.getValue().forEach(value -> response.addHeader(header.getKey(), value));
        }
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (ConnectException | HttpTimeoutException ex) {
            throw new GatewayException(HttpStatus.SERVICE_UNAVAILABLE, "Upstream no disponible", ex);
        } catch (IOException ex) {
            throw new GatewayException(HttpStatus.BAD_GATEWAY, "Respuesta inválida del upstream", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GatewayException(HttpStatus.SERVICE_UNAVAILABLE, "Solicitud interrumpida", ex);
        }
    }
}
