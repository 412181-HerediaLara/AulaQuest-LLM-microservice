# fake-gateway (laboratorio)

Simulador de API Gateway para el laboratorio. Es la única entrada de los perfiles `workbench` y de las demos (reemplaza al antiguo mock Nginx, ya eliminado).
**Solo para desarrollo local.** No es un gateway real: el secreto HS256 es de laboratorio y
nunca debe apuntar a servicios reales ni exponerse a internet.

## Qué hace

- `POST /lab/login` (`{"personaId": "..."}`) emite la cookie `fu_at` (HttpOnly, SameSite=Lax) con un
  JWT HS256 (`sub`, `roles`, `sid`, `aud`, `scope`, `token_use=user`).
  Personas: `admin-plataforma`, `profesor`, `gestor-academico`, `profesor-solo-lectura`.
- `POST /lab/logout` borra la cookie.
- Descarta de toda petición entrante las cabeceras de identidad (`X-Delegated-User`,
  `X-Teacher-Course-Ids`, `X-Workbench-Profile`, `X-User-*`, `X-Service-*`, `X-Principal-Type`,
  `X-Session-Id`) y solo inyecta las derivadas del llamante validado:
  - `fu_at` válida → `X-Principal-Type: user`, `X-User-Id`, `X-User-Roles`, `X-Session-Id`.
  - Bearer M2M válido → `X-Principal-Type: service`, `X-Service-Id`, `X-Service-Scopes`; conserva el bearer.
  - Si llegan ambos, gana el Bearer: nunca se mezclan.
- Códigos: 401 sin credencial o credencial inválida/vencida; 403 por audiencia o scope; 404 para
  rutas no configuradas (p. ej. `/api/courses/**`, prefijo eliminado); 503 si el destino no está
  configurado, no responde o agota el timeout; 502 si el upstream devuelve HTTP inválido.
  Todas las respuestas de error son RFC 7807.
- Conserva `traceparent` y `X-Request-Id` válidos; genera los que falten o sean inválidos.

## Rutas (configuración en `src/main/resources/application.yml`)

| Patrón | Destino (variable) | Acceso |
|---|---|---|
| `/api/users/public/auth/token` | `PLATFORM_FIXTURES_URL` | público |
| `/api/course/**` | `PLATFORM_FIXTURES_URL` | aud `course-service`, scope `course.enrollment.read` |
| `/api/llm/**` | `LLM_SERVICE_URL` | aud `llm-service` |

El destino de `platform-fixtures` es un valor provisional (`127.0.0.1:8091`); ajustarlo cuando
ese módulo fije su puerto.

## Arranque

Requiere Java 21 y el repositorio clonado. Desde la raíz del repo:

```bash
# Compilar y verificar (tests, Checkstyle, PMD, cobertura >= 90%)
./mvnw -pl labs/infra/fake-gateway -am clean verify

# Empaquetar y arrancar (escucha solo en 127.0.0.1)
./mvnw -pl labs/infra/fake-gateway -am package -DskipTests
java -jar labs/infra/fake-gateway/target/lab-fake-gateway-0.0.1-SNAPSHOT.jar
```

Variables opcionales: `FAKE_GATEWAY_PORT` (8080), `FAKE_GATEWAY_BIND` (127.0.0.1),
`FAKE_GATEWAY_JWT_SECRET` (secreto de laboratorio por defecto; mínimo 32 bytes),
`LLM_SERVICE_URL` (http://127.0.0.1:8086), `PLATFORM_FIXTURES_URL` (http://127.0.0.1:8091).

Prueba rápida:

```bash
curl -i -X POST localhost:8080/lab/login -H 'Content-Type: application/json' -d '{"personaId":"profesor"}'
```

No publicar el puerto en ninguna interfaz pública ni en un proxy de internet.
