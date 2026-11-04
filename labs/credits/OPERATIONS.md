# Operación opt-in del catálogo y bindings

Herramientas de operador, sin dependencia runtime de Python en llm-service. Requieren Python 3
y Docker Compose en el host del proyecto; no agregan endpoints ni migraciones. Por defecto no
conectan a Docker ni escriben BD. Los archivos aprobados viven FUERA del checkout y no contienen
claves. La matriz versionada es una fotografía, nunca una configuración universal.

## Preparación y validación offline

1. Copiar el catálogo propuesto a un archivo externo. Aprobar política, importes USD/1000 e instante
   efectivo con zona horaria. No sustituir effective_from=null por now() automáticamente.
2. `python3 -B /ruta/repo/labs/credits/catalog.py /ruta/externa/catalogo-aprobado.json`
   valida campos, escala exacta NUMERIC(12,6), UUID y versiones sin conectar a Docker.
   La propuesta incompleta debe fallar. No redondea precios: 0.00007500 equivale exactamente
   a 0.000075; 0.0000001 se rechaza. No carga descuentos ni precios por credencial.
3. Revalidar en solo lectura imagen/JAR, modelos efectivos, credenciales, huellas canónicas,
   snapshots y filas existentes con la matriz. Repetir si cambió un modelo, key o cohorte.
4. `python3 -B /ruta/repo/labs/credits/catalog.py /ruta/externa/catalogo-aprobado.json --emit-sql --approval-reference REFERENCIA`
   muestra una transacción concreta para revisión, sin ejecutarla. Guardar su hash y aprobación
   por el canal operativo. No añadir este resultado con datos de entorno al repositorio.

## Carga futura: solo con autorización explícita

Dentro de `~/llm-service`, con el archivo aprobado y la imagen revalidada:

```bash
python3 -B /ruta/repo/labs/credits/catalog.py /ruta/externa/catalogo-aprobado.json \
  --apply --approval-reference REFERENCIA_APROBADA --expected-image IMAGEN_APROBADA
```

Este comando NO fue ejecutado sobre el servidor compartido. Exige el directorio exacto y la
imagen running aprobada, utiliza solamente `docker compose -p llm-service -f compose.server.yaml`,
psql sin archivos de inicio y ON_ERROR_STOP. Usa transacción SERIALIZABLE y lock asesor exclusivo
del importador, timeout de locks 5s y de sentencias 30s. Inserta únicamente filas nuevas; no
UPDATE/DELETE/repair, ni cambio de asignaciones, cuentas o saldos. Crea solo una tabla temporal
de trabajo que desaparece al cerrar la transacción, sin modificar el esquema persistente.

Repetir el mismo contenido y UUID no duplica. UUID con contenido distinto, misma pareja/modelo
y fecha con otro UUID, o una revisión posterior ya existente abortan todo el lote. Una carrera
serializable puede requerir reintento del mismo archivo después de revisar el error. Un replay de
una revisión antigua tampoco se fuerza si ahora hay otra posterior. Nunca ajustar timestamps/UUID
para eludir conflictos. La salida devuelve las filas persistidas y la referencia de aprobación;
el operador conserva esa evidencia sin secretos (no se agrega una autoridad de auditoría nueva).
La tabla ya tiene índice único provider/model/effective_from desde V82.

La referencia CLI identifica una autorización humana; no la sustituye ni certifica tarifas.
No ejecutar en una cuenta de proveedor ni llamar a inferencia para probar el catálogo. Un fallo
de permisos/conexión/SQL aborta con error. La comprobación de imagen no evita un despliegue
concurrente externo: la ventana sin otros operadores sigue siendo requisito.

## Binding y configuración externa

La carga del catálogo NO habilita ENFORCE. Confirmar mediante SELECT que cada UUID de precio
es el seleccionado por effective_from para ese provider/model. No reemplazar por fallback plano.
Completar exactamente un binding por deployment facturable con huella de la credencial efectiva,
price-source, máximo de salida y cota de entrada CERTIFICADA. No hay certificación Groq aprobada
en esta entrega: los placeholders de bindings-propuestos.yaml deben impedir su uso.
No usar la ventana 131072 ni el estimador de contexto como sustituto de esa cota.

Para la configuración externa, usar `compose.economy.yaml` en lugar de aplicar el patch histórico
server-prices.proposed.patch. El override no cambia imagen/perfil/flags y no se carga por defecto.
El archivo externo debe contener exclusivamente llm.gateway.economy.individual.prices y debe
revisarse antes de importar: Spring puede leer otras propiedades si alguien las agrega allí.

Después de aprobación humana, desde el proyecto servidor, establecer LLM_ECONOMY_PRICES_FILE
al archivo externo aprobado, con permisos mínimos, y validar (no imprime valores resueltos):

```bash
docker compose -p llm-service -f compose.server.yaml -f /ruta/repo/labs/credits/compose.economy.yaml config --quiet
```

No usar optional:file:; un archivo faltante o directorio creado accidentalmente debe fallar.
El montaje usa read_only y create_host_path=false. Rechazar si ya existe SPRING_CONFIG_IMPORT
aprobado que este override sobrescribiría; combinarlo requiere revisar un diff específico.

Con catálogo y cotas acreditados, aprobar un diff de flags coherente: modo ENFORCE,
observation/charging/protection/recovery=true, functions=TUTOR, solo una cohorte de prueba,
importe inicial respaldado, mínimo aprobado, corte UTC no retroactivo y referencia estable.
No introducir B8, TRACKING, MANAGED, v2 ni multidomain.

Diff de valores no sensibles que debe concretarse para autorización, contra la fotografía OFF
de la matriz (no es un archivo importable; los símbolos pendientes impiden su aplicación):

| Variable | Antes | Propuesta a aprobar |
|---|---|---|
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_MODE | OFF | ENFORCE |
| LLM_GATEWAY_ECONOMY_OBSERVATION_ENABLED | false | true |
| LLM_GATEWAY_ECONOMY_CHARGING_ENABLED | false | true |
| LLM_GATEWAY_ECONOMY_BALANCE_PROTECTION_ENABLED | false | true |
| LLM_GATEWAY_ECONOMY_RECOVERY_ENABLED | false | true |
| LLM_GATEWAY_ECONOMY_ENABLED_FUNCTIONS | vacío | TUTOR |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_COHORTS | vacío | C única aprobada |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_INITIAL_ALLOCATION_USD | vacío | importe respaldado aprobado |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_MINIMUM_AVAILABLE_USD | 0 | mínimo aprobado, sin inventar importe |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_ACTIVATION_CUTOFF | vacío | T UTC aprobado |
| LLM_GATEWAY_ECONOMY_INDIVIDUAL_ACTIVATION_REFERENCE | vacío | referencia estable aprobada |
| SPRING_CONFIG_IMPORT | ausente, revalidar | file:/etc/llm/economy-prices.yaml |

La lista multidomain y credential-availability permanecen con su baseline; no se activa otro
resolver fijo. Conservar los flags de B8/v2 deshabilitados. La asignación automática positiva
debe estar respaldada por la bolsa; no usar los importes sintéticos del laboratorio.
Para el corte: detener entradas de prueba, registrar T prospectivo y baseline del ledger,
esperar T y arrancar con T ya alcanzado (readiness rechaza un corte futuro). Usar una
referencia estable en reintentos. No reprocesar llamadas anteriores ni rellenar movimientos
históricos. Revisar operaciones previas/pendientes antes de autorizar el corte.

Preflight pendiente antes de cualquier recreación: verificar cuatro bindings y dos snapshots
vigentes, evidencia BYTE_BPE por etapa, misma imagen/JAR aprobados, cohorte única y cuenta de
control fuera de ella, ausencia de overrides/activaciones personales nuevos, saldo y reservas
coherentes, sin incertidumbres abandonadas. Health UP no acredita esos requisitos.

Únicamente después de autorización sobre ese diff y ventana, el comando de recreación sería:

```bash
docker compose -p llm-service -f compose.server.yaml -f /ruta/repo/labs/credits/compose.economy.yaml \
  up -d --no-deps --no-build --pull never --force-recreate llm-service
```

No se ejecutó. Comprobar misma imagen/JAR, health, métricas y coherencia financiera; distinguir
cohorte seleccionada de control. Observación/recovery/recreación afectan al proceso global.

## Rollback

Parar tráfico de prueba y aprobar conjuntamente modo OFF, charging=false y funciones vacías;
recrear solo la app con la misma composición. Mantener observation/protection/recovery mientras
existan EXPOSED, retenciones o liquidaciones inciertas. No apagar reconciliación para borrar deuda.
Después del cierre demostrado, restaurar el baseline sin overlay y sus flags originales.
Durante la primera etapa del rollback conservar también el montaje de bindings: no quitar
el archivo o sus snapshots mientras una recuperación pueda necesitarlos. Repetir el mismo
comando de recreación anterior después de revisar el diff OFF/charging=false/functions vacío;
solo tras cerrar las obligaciones usar la composición original sin el segundo `-f`.
No borrar filas de precio aplicadas ni movimientos: los snapshots históricos deben conservarse.
Si una tarifa fue errónea, no corregirla retroactivamente; revisar una nueva versión autorizada
y el tratamiento de operaciones pendientes antes de aplicarla. El rollback no devuelve gastos
ni asignaciones: solo apaga nuevas admisiones. No usar down ni recrear postgres/mesh.

## Pruebas locales

`python -B -m unittest discover -s labs/credits -p test_catalog.py -v` valida el importador y crea
su propio PostgreSQL desechable sin red ni puertos. Usa V82 sin modificarla. No usa el proyecto
compartido ni credenciales reales. `./labs/credits/run.ps1` ejecuta el laboratorio económico
MockMvc + HTTP loopback + ledger real: ahora son cuatro casos focalizados, incluidos precios
ausentes, referencia distinta y vigencia futura. Los precios de test siguen separados de los
valores públicos propuestos; no constituyen aprobación productiva.
