package ar.edu.utn.frc.tup.piv.llm.application.service;

import org.springframework.stereotype.Component;

/** Lo que "Probar conexión" y el registro de modelos usan del descubrimiento:
 * el caché por credencial guardada y la lista de modelos permitidos.
 * @param results último resultado de cada credencial guardada
 * @param allowlist modelos que el servidor permite descubrir y registrar */
@Component
public record ProviderDiscovery(ConnectionTestResults results, DiscoveryAllowlist allowlist) { }
