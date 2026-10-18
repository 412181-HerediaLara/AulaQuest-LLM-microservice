package ar.edu.utn.frc.tup.piv.fakegateway.routing;

import ar.edu.utn.frc.tup.piv.fakegateway.config.FakeGatewayProperties;
import ar.edu.utn.frc.tup.piv.fakegateway.error.GatewayException;
import ar.edu.utn.frc.tup.piv.fakegateway.identity.Caller;
import ar.edu.utn.frc.tup.piv.fakegateway.identity.CredentialResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Punto de entrada único del simulador: autentica según la ruta configurada y
 * reenvía al upstream.
 * Las rutas de /lab tienen prioridad por ser más específicas.
 */
@RestController
public final class ProxyController {

    /** Rutas configuradas. */
    private final FakeGatewayProperties properties;
    /** Resolutor de credenciales. */
    private final CredentialResolver credentials;
    /** Reenvío al upstream. */
    private final UpstreamProxy upstreamProxy;
    /** Comparador de patrones Ant. */
    private final AntPathMatcher matcher = new AntPathMatcher();

    /**
     * Crea el controlador.
     *
     * @param settings rutas configuradas
     * @param resolver resolutor de fu_at y Bearer M2M
     * @param forwarder reenvío al upstream
     */
    public ProxyController(FakeGatewayProperties settings, CredentialResolver resolver, UpstreamProxy forwarder) {
        this.properties = settings;
        this.credentials = resolver;
        this.upstreamProxy = forwarder;
    }

    /**
     * Resuelve la ruta, valida la credencial y reenvía la petición.
     *
     * @param request petición entrante
     * @param response respuesta a completar
     * @throws IOException si falla la E/S con el cliente
     */
    @RequestMapping("/**")
    public void proxy(HttpServletRequest request, HttpServletResponse response) throws IOException {
        FakeGatewayProperties.Route route = findRoute(request.getRequestURI());
        Optional<Caller> caller = Optional.empty();
        if (route.access() == FakeGatewayProperties.Access.PRIVATE) {
            Caller resolved = credentials.resolve(request)
                    .orElseThrow(() -> new GatewayException(HttpStatus.UNAUTHORIZED, "Falta credencial: fu_at o Bearer M2M"));
            authorize(route, resolved);
            caller = Optional.of(resolved);
        }
        upstreamProxy.forward(request, response, route, caller);
    }

    private FakeGatewayProperties.Route findRoute(String path) {
        return properties.routes().stream()
                .filter(route -> matcher.match(route.pattern(), path))
                .findFirst()
                .orElseThrow(() -> new GatewayException(HttpStatus.NOT_FOUND, "Ruta no configurada en el simulador"));
    }

    private static void authorize(FakeGatewayProperties.Route route, Caller caller) {
        if (route.audience() != null && !caller.audiences().contains(route.audience())) {
            throw new GatewayException(HttpStatus.FORBIDDEN, "Audiencia inválida para " + route.name());
        }
        if (route.scope() != null && !caller.scopes().contains(route.scope())) {
            throw new GatewayException(HttpStatus.FORBIDDEN, "Scope insuficiente para " + route.name());
        }
    }
}
