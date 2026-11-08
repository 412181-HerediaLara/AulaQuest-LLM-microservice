# Preparación offline de catálogo y configuración

Para Groq GPT-OSS en el cierre de Créditos V1, usar la [guía actual](../../docs/06-operacion-calidad-y-pruebas/preparacion-precios-enforce/cierre-creditos-v1.md) y `MODEL_CONTEXT`. Las referencias históricas a `BYTE_BPE` de abajo no son la cota aplicable a esos dos modelos.

Esta PR entrega artefactos de revisión, sin un ejecutor de cargas sobre la BD compartida.
`catalog.py` no importa subprocess, no se conecta a Docker/BD y no acepta `--apply`,
`--expected-image` ni `--approval-reference`. Una etiqueta CLI no acredita autorización.
La carga real corresponde al propietario de datos/Operaciones mediante su procedimiento
aprobado, permisos efectivos y registro de cambio. No se incorpora un endpoint, rol nuevo
ni sistema paralelo de aprobaciones. No se cambian contratos ni esquema persistente.

## Autorización del alcance y de la propuesta SQL

El responsable de G03 autoriza expresamente mantener en la misma PR #402 la corrección de
cotización, las pruebas y laboratorio E2E, las herramientas operativas auxiliares, la matriz
de precios/bindings, la preparación de configuración ENFORCE y la documentación necesaria.
Esta autorización cubre únicamente desarrollo y documentación; no requiere dividir la PR.

Para catalog.py --emit-sql autoriza conservar la generación offline de SQL propuesto para
revisión humana. **No autoriza ejecutar DML, modificar bases compartidas, cargar precios
reales ni activar ENFORCE.** Los datos de fixtures de tests son sintéticos y efímeros;
no se interpretan como una carga operativa de catálogo o una autorización de producción.

Esto autoriza el alcance y la emisión offline. No acredita que la persona operadora sea
dueña de datos ni autoriza ejecutar la propuesta en el servidor; esa aprobación continúa
siendo independiente, específica, humana y revisada.

El DML de --emit-sql se prepara solo como artefacto revisable y se prueba únicamente en
PostgreSQL efímero. La ejecución real sigue siendo humana, revisada y con autorización
específica del propietario de datos/Operaciones sobre catálogo, hash, fecha, entorno y
ventana; conservar ticket, aprobador e identidad de ejecución. La referencia CLI no
sustituye ninguna de esas evidencias. Sin esa autorización, no se ejecuta la propuesta.

## Catálogo: validar y preparar, sin ejecutar

1. Copiar la propuesta a un archivo externo. Aprobar por el proceso humano aplicable las
   tarifas USD/1000, política de caché/razonamiento, UUID e instante efectivo con zona horaria.
   No convertir `effective_from=null` en now() automáticamente.
2. Validar sin conexión:

```bash
python3 -B /ruta/repo/labs/credits/catalog.py /ruta/externa/catalogo-propuesto.json
```

Rechaza datos incompletos, UUID/versiones duplicados y precios no representables exactamente
como NUMERIC(12,6). No redondea: 0.00007500 equivale a 0.000075; 0.0000001 falla.
No representa descuentos de caché ni condiciones distintas por credencial.

3. Generar una propuesta SQL para revisión, sin conexión ni ejecución:

```bash
python3 -B /ruta/repo/labs/credits/catalog.py /ruta/externa/catalogo-propuesto.json \
  --emit-sql --proposal-reference REFERENCIA_DE_PROPUESTA
```

La referencia identifica la propuesta, NO una autorización ni una auditoría de cambios.
La transacción propuesta es append-only y SERIALIZABLE, con lock asesor, timeout de locks
5s y sentencias 30s. Un replay idéntico no duplica; UUID con contenido distinto, misma
versión con otro UUID o revisión posterior existente abortan el lote. No elimina ni corrige
filas históricas, saldos o cuentas. Su tabla de trabajo es temporal y desaparece al cerrar.
Estas propiedades se probaron exclusivamente sobre PostgreSQL efímero usando el esquema V82.

No hay comando de ejecución compartida en esta herramienta. El operador autorizado debe
revalidar el SQL, imagen/JAR, candidatos, snapshots actuales, fechas y las condiciones del
entorno antes de una carga por su canal aprobado. Conservar el hash de los artefactos, ticket,
aprobación del dueño de datos, identidad del ejecutor y filas verificadas después. El texto
`proposal_reference` no sustituye ese registro. No encadenar el generador directamente a psql.

## Preflight de imports de Spring sin reemplazar los anteriores

`compose.economy.yaml` contiene únicamente un montaje de solo lectura, con
`create_host_path=false`; no define environment ni activa bindings por sí solo.
Se retiró el patch histórico que reemplazaba SPRING_CONFIG_IMPORT. Para componer el import
se utiliza `config_overlay.py`, herramienta offline sin acciones Docker ni recreaciones.

El preflight recibe JSON RESUELTO de la composición actualmente aprobada y preserva en orden
el valor completo de SPRING_CONFIG_IMPORT. Agrega obligatoriamente
`file:/etc/llm/economy-prices.yaml`. Si ya está presente una vez, conserva el valor. Rechaza
imports heredados/null, ubicaciones vacías, rutas económicas incompatibles/optional/duplicadas,
URLs con credenciales o parámetros y overrides Spring en JVM/command/SPRING_APPLICATION_JSON.
No copia otras variables ni sus valores privados al archivo generado, no imprime el JSON y
no sobrescribe archivos existentes. El destino debe estar fuera del repositorio.

Comandos PROPUESTOS, únicamente después de autorizar esta lectura y los artefactos locales,
desde `~/llm-service` (incluir todos los `-f` vigentes si existe otro overlay aprobado):

```bash
umask 077
docker compose -p llm-service -f compose.server.yaml config --format json | \
  python3 -B /ruta/repo/labs/credits/config_overlay.py --output /ruta/externa/imports-aprobables.json
```

El JSON resuelto circula solo por stdin: no usar tee, transcript ni imprimirlo, porque puede
contener secretos ajenos a los imports. El script solo conserva el import revisable. Un error
falla antes de generar un overlay utilizable; no se omite manualmente la validación para
hacer pasar una configuración incompatible. Revisar también propiedades efectivas al arrancar
si hay fuentes superiores que Compose no representa. El preflight no inventaría ese estado.

El archivo externo de bindings debe contener exclusivamente
`llm.gateway.economy.individual.prices`, nunca claves. Revalidar los cuatro deployments,
credenciales, huellas, sources y cotas; los placeholders de la matriz no son utilizables.
Establecer LLM_ECONOMY_PRICES_FILE por el procedimiento aprobado y validar sin imprimir secretos:

```bash
docker compose -p llm-service -f compose.server.yaml \
  -f /ruta/repo/labs/credits/compose.economy.yaml \
  -f /ruta/externa/imports-aprobables.json config --quiet
```

Usar la misma composición en cualquier operación posteriormente autorizada; no aplicar solo
un overlay generado sobre una base diferente. Repetir preflight si cambian los archivos,
variables o fuentes de configuración. El montaje aislado no cambia los imports previos.
Las pruebas de regresión realizan esta combinación con Compose real y datos sintéticos.

## Paquete de activación para autorización operativa separada

La PR no activa ENFORCE ni ejecuta recreaciones. Antes de aprobar el diff final se requiere:
catálogo verificado por el propietario de datos, política económica aprobada, `MODEL_CONTEXT`
solo para los dos GPT-OSS y la URL canónica de Groq, bindings de cada candidato facturable,
imagen/JAR revalidados, cohorte única, asignación inicial respaldada y saldos coherentes.
La cota 131072 se usa como máximo financiero de entrada para inferencias aceptadas; los
rechazos sin usage conservan la reserva incierta. Otros modelos necesitan su propia cota.

| Variable | Fotografía previa | Valor a concretar y aprobar |
|---|---|---|
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_MODE | OFF | ENFORCE |
| LLM_GATEWAY_ECONOMY_OBSERVATION_ENABLED | false | true |
| LLM_GATEWAY_ECONOMY_CHARGING_ENABLED | false | true |
| LLM_GATEWAY_ECONOMY_BALANCE_PROTECTION_ENABLED | false | true |
| LLM_GATEWAY_ECONOMY_RECOVERY_ENABLED | false | true |
| LLM_GATEWAY_ECONOMY_ENABLED_FUNCTIONS | vacío | TUTOR |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_COHORTS | vacío | una C aprobada |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_INITIAL_ALLOCATION_USD | vacío | importe respaldado aprobado |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_MINIMUM_AVAILABLE_USD | 0 | mínimo aprobado |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_ACTIVATION_CUTOFF | vacío | T UTC aprobado |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_ACTIVATION_REFERENCE | vacío | referencia estable aprobada |
| SPRING_CONFIG_IMPORT | valor efectivo previo | mismo valor + import obligatorio, generado por preflight |

Mantener B8/v2 apagados, multidomain vacío y credential-availability en su baseline.
Detener entradas de prueba, registrar T prospectivo y baseline del ledger, esperar T y
arrancar con T ya alcanzado. No reconstruir cargos de llamadas anteriores. Health UP no
acredita el preflight ni las invariantes financieras. Observación/recovery/recreación son
globales al proceso aunque la admisión ENFORCE quede limitada a una cohorte.

## Rollback para incluir en el cambio autorizado

Detener tráfico de prueba y aprobar modo OFF, charging=false y funciones vacías. Recrear
solo llm-service con la misma imagen y composición aprobadas, sin afectar postgres/mesh.
Preservar observation/protection/recovery, catálogo y bindings mientras existan EXPOSED,
retenciones o liquidaciones inciertas. No apagar reconciliación ni borrar precios/movimientos.
Solo después de demostrar el cierre de obligaciones puede restaurarse el baseline completo
sin overlays. El rollback apaga nuevas admisiones; no devuelve gastos ni asignaciones.
Una tarifa errónea requiere tratamiento prospectivo autorizado, nunca UPDATE retroactivo.

## Validación local

```bash
python -B -m unittest discover -s labs/credits -p 'test_*.py' -v
```

Los tests de catálogo ejecutan únicamente SQL propuesto en su propio PostgreSQL descartable,
sin red ni puertos. Los de imports comprueban preservación, rechazo, confidencialidad y merge
real de Compose sin levantar servicios. Esta suite Python es separada del gate Maven; la PR
no atribuye su cobertura a JaCoCo. El laboratorio económico de `run.ps1` continúa en Failsafe,
fuera del JAR y sin proveedor pago. Los gates completos Java se acreditan por separado.
