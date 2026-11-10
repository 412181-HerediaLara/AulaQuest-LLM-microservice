# 02 — Arquitectura y plataforma

Esta carpeta describe **dónde empieza y termina el servicio**, cómo se despliega y qué reglas de
plataforma no se pueden eludir. Leela antes de modificar backend, configuración, comunicación entre
servicios o dependencias.

## Qué vas a encontrar

1. [Arquitectura y stack](01-arquitectura-y-stack.md): componentes, responsabilidades, decisiones
   tecnológicas y límites del backend.
2. [Sincronización de arquitectura y despliegue](02-sincronizacion-arquitectura-y-despliegue.md):
   acuerdos y contexto de la plataforma compartida.
3. [Herramientas y librerías](03-herramientas-y-librerias.md): dependencias y propósito de cada
   herramienta.
4. [Estructura del backend](04-estructura-del-backend.md): organización de paquetes y capas.
5. [Servicios Docker](05-servicios-docker.md): dependencias locales y operación del entorno.
6. [Gateway y discovery](06-gateway-y-discovery/README.md): red, Eureka, ruteo, identidad,
   comunicación micro a micro, resiliencia y pruebas obligatorias.
7. [Arquitectura y fronteras](../02-arquitectura-y-fronteras.md): referencia breve del límite entre Tema 07 y
   las demás partes de la plataforma.
8. [Límites, seguridad de skills y evaluador](08-limites-seguridad-de-skills-y-evaluador.md):
   protección preventiva de cuota/contexto, límites de carga administrados, deshabilitación y
   revisión de skills por seguridad, y el modelo de evaluador único sin fallback
   (D-27 a D-38 y D-88 a D-91).
9. [Moderador fake (perfil `moderacion-fake`)](09-moderador-fake-moderacion-fake.md): qué hace, para
   qué se hizo, cómo se prende y apaga con `SPRING_PROFILES_ACTIVE` y en qué se diferencia del
   moderador real.
10. [Moderación: traducción por proveedor](10-moderacion-traduccion-por-proveedor.md): cómo cada
   IA del rotativo se traduce a una severidad (`ProviderVerdict`) y cómo sumar un proveedor nuevo.
11. [Moderación: corpus editable por el ADMIN](11-moderacion-corpus-editable.md): diseño de MOD-H09
   (tablas, versiones, auditoría, reglas y scope). Implementado (PR #139).
12. [Moderación: golden coherente con el corpus](12-moderacion-golden-coherente.md): diseño de MOD-H12. El
   examen se deriva del corpus, se versiona y nunca se usa para calibrar.
13. [Moderación: guion de la demo del panel](13-moderacion-guion-demo-panel.md): cómo mostrar en unos
   20 minutos el panel de IAs, el chat simulado y las pestañas Corpus y Política (editar el corpus,
   calibrar, activar y volver atrás), y qué se verificó.
14. [API keys en el Vault y modelos por curso](14-api-keys-vault-y-modelos-por-curso.md): diseño de
   ADR-027. Keys de proveedor en el Vault de la plataforma, alcance global y por curso, rotación
   sin perder modelos, override de modelo por función y curso, y autorización desde el front.
15. [Moderación: vista general](15-moderacion-vista-general.md): puerta de entrada al moderador (EP-08).
   Recorrido de un candidato, partes, código, configuración, reversiones de chat y dónde está el detalle.
16. [Moderación: política versionada](16-moderacion-politica-versionada.md): diseño de MOD-H10a y MOD-H10b.
   Versiones, caché de respuestas, calibrar, vista previa con examen, activar sin reiniciar y volver atrás.
17. [Moderación: moderador configurable en el backoffice](17-moderacion-backoffice-configurable.md):
   qué configura el ADMIN, versiones, recalibración con elección y conexiones con llm-service y chat,
   con su [maqueta](17-moderacion-backoffice-configurable-maqueta.html). Propuesta para revisión; no hay código.
18. [Moderación: capacidad con mucho volumen](18-moderacion-capacidad-y-volumen.md): qué pasa cuando el
   diccionario corregido manda mucho a la IA, qué protecciones hay y qué falta (cupo por proveedor, cola,
   Gateway, reintentos de chat, prueba de carga). Propuesta.
19. [Moderación: orden de los proveedores](19-moderacion-orden-de-proveedores.md): orden propuesto
   (determinístico, triage opcional con JEV, IA principal paga, respaldo gratis, cola), costos y panel de
   proveedores. Propuesta con decisiones abiertas.
21. [Moderación: servicio de toxicidad ONNX](21-moderacion-servicio-toxicidad-onnx.md): el clasificador que
   vive en su propio repositorio y en Azure Container Apps; contrato, despliegue, cómo se enciende por entorno
   o desde Back Office, errores y rotación de la key.
22. [Aislamiento por organización](22-aislamiento-por-organizacion.md): cómo llega la organización a cada
   pedido y worker, las decisiones M1 a M12, qué es de cada organización (keys, modelos, plata, contenido
   institucional, evaluador y políticas), catálogo y valores por defecto, tablas, tests de guarda,
   migraciones, despliegue y pendientes. Leelo antes de agregar una tabla, una ruta `/admin` o un worker.

15. [AI Gateway interno y economía durable](15-ai-gateway-y-economia-durable.md): entrada para
    entender ejecución, perfiles, once diagramas, ledger, intentos físicos e integraciones/ownership.

## Cómo leerla

Para entender el servicio, empezá por `01`, seguí por `04` y después `06`. Consultá `02`, `03` y
`05` cuando el cambio involucre despliegue, librerías o infraestructura. El README de Gateway tiene
su propio orden porque sus reglas se aplican a toda comunicación de red.

Para la moderación empezá por `15`, que ordena el resto (`09`, `10`, `11`, `12`, `13` y `16`).

Arquitectura explica el mecanismo y las fronteras; no define por sí sola los campos de una llamada.
Antes de crear o cambiar un endpoint/evento, continuá con [`contracts/`](../contracts/README.md).

## Resultado esperado al terminar

Deberías poder identificar la capa donde vive un cambio, saber por qué el Gateway es obligatorio y
distinguir una dependencia interna de un contrato con otro microservicio.
