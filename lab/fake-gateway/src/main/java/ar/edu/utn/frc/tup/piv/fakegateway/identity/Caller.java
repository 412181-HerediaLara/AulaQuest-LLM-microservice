package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import java.util.Set;

/**
 * Llamante autenticado: una persona (fu_at) o un servicio (Bearer M2M). Nunca
 * ambos a la vez.
 */
public sealed interface Caller permits UserCaller, ServiceCaller {

    /**
     * Audiencias declaradas en el token.
     *
     * @return conjunto de audiencias
     */
    Set<String> audiences();

    /**
     * Scopes declarados en el token.
     *
     * @return conjunto de scopes
     */
    Set<String> scopes();
}
