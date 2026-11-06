# Consulta B8 por comprador y orden — volumen sintético

Medición local 2026-11-02, PostgreSQL 16.15, Docker Linux sobre Windows.
Reproducir desde raíz, sin npm ni servicios reales:

```powershell
node scripts/benchmark-b8-order.cjs target/b8-order-benchmark
```

El script crea y elimina su propio contenedor sin puertos publicados ni volúmenes persistentes.
Lee ambas consultas de `queries.sql`, sustituye solo los parámetros por identidades
sintéticas y ejecuta `EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)` tres veces por consulta/volumen.
`JdbcMarketChannelQueryTest` captura la consulta enviada realmente a JDBC y la compara con la
primera plantilla, ignorando solo espacios; así un cambio semántico o de parámetros falla en
el gate sin depender del formato ni de una regex sobre Java. El lector Node rechaza nombres,
sentencias y cantidades de parámetros inesperados antes de crear el contenedor:

```powershell
node --test scripts/b8-benchmark-queries.test.cjs
```

Compara resultados completos con una alternativa de agregado global materializado por lote,
antes de filtrar comprador/orden. Ambos resultados deben ser idénticos o el script falla.
No cambia configuración del planner para forzar índices.

| Cohortes | Alumnos | Órdenes | Lotes | Postings | Comprador/orden, ms (3 muestras) | Global, ms (3 muestras) |
|---|---:|---:|---:|---:|---|---|
| 10 | 2500 | 10000 | 50000 | 400000 | 0.927 / 0.832 / 1.280 | 821.297 / 782.176 / 782.951 |
| 40 | 10000 | 40000 | 200000 | 1600000 | 0.969 / 0.830 / 0.914 | 2477.815 / 2432.393 / 2303.294 |

Cada alumno tiene cuatro órdenes y veinte lotes; cada orden entrega cinco lotes; cada lote tiene
ocho postings de asignación, consumo, reserva/liberación y cobertura. Se agregan cohortes ajenas
manteniendo idéntico al comprador consultado. `ANALYZE` actualiza estadísticas tras cada carga.

Los planes locales usan `credit_lots_fifo` y `credit_postings_position`: filtran los veinte lotes
del comprador y dejan cinco de la orden; leen cuarenta postings relevantes. Tocan 71 bloques
compartidos en ambos volúmenes (primera muestra grande: 60 hits + 11 reads; las restantes: 71 hits).
El agregado global toca 452566 bloques en el volumen menor y aproximadamente 1.37 millones en el
mayor, además de materialización/temporales que pueden verse en los planes JSON.

Conclusión acotada: con este dataset y comprador fijo, cuadruplicar el ledger de otras cohortes
no amplió los lotes/postings ni bloques consultados por el camino vigente. El agregado global sí
creció. No se requiere un cambio de índices ni se afirma una mejora nueva de código.

Límites: es un benchmark de lectura de una **proyección sintética** de cuatro tablas con columnas,
tipos e índices relevantes de producción, sin todo el esquema Flyway ni triggers de escritura.
La migración y garantías económicas se prueban por separado con el esquema completo en IT.
No hay concurrencia HTTP, latencia de red, multitenancy con distribución desigual, comprador con
millones de lotes, SLA ni prueba de carga productiva. El índice FIFO todavía recorre los lotes del
comprador dentro de la cohorte: no se afirma coste constante frente al crecimiento de ese comprador.
Los tiempos dependen de hardware/cache y de otras pruebas locales simultáneas.

`summary.json` conserva las doce mediciones históricas y versión de PostgreSQL. Los cuatro planes
crudos se retiraron del árbol de revisión; siguen consultables en el
[snapshot histórico 8e19f1756](https://github.com/2026-P4-BE/tpi-llm/tree/8e19f1756/docs/registro/evidencia-b8-rendimiento)
y se prepara un ZIP fuera del árbol versionado para adjuntarlo a la PR. Corresponden a la segunda
muestra de cada combinación (cache caliente). El script reproduce las tres muestras y todos los
planes en el directorio de salida indicado, apto para adjuntar como artefacto. `queries.sql` es
la fuente única de las dos plantillas del benchmark; el SQL de producción se controla por test.
