# Numeración de ADR: colisión entre el registro narrado y la carpeta `adr/`

Fecha: 2026-10-13. Gobierno de ADR (Tema 07).

## Qué se encontró

Existen **dos series** con el mismo prefijo `ADR-0NN` que hoy **se solapan**, de modo que un
`ADR-024`/`ADR-025` sin calificar es **ambiguo**:

| Número | Registro narrado (`docs/00-gobierno-y-evolucion/02-decisiones-y-pendientes.md`) | Carpeta `docs/00-gobierno-y-evolucion/adr/` |
|---|---|---|
| `ADR-024` | Clasificador de intención del tutor (modelo chico por M1) — decisión 2026-10-05 | Aprobación de dependencias OCR y migraciones RAG |
| `ADR-025` | Apelación y corrección de una nota (US #4424) — decisión 2026-10-09 | Arquitectura de la doble implementación de RAG (SIN IA / CON IA) |

La causa es una convención **inconsistente** entre los propios archivos: el `adr/ADR-021` declara que
su ID es "local de la carpeta `adr/`", mientras que el `adr/ADR-023` dice tomar 023 "porque 001–022 ya
están usados en el registro narrado **o** en esta carpeta" (esto es, una **única** secuencia
compartida). Al seguir el registro narrado agregando ADR-024 y ADR-025, se chocó con los IDs que la
carpeta ya había tomado.

## Por qué importa

- Una cita desnuda como "ver ADR-025" no dice cuál de los dos documentos aplica. Hoy ya ocurre en
  [`01-fuentes-de-verdad-y-convenciones.md`](../00-gobierno-y-evolucion/01-fuentes-de-verdad-y-convenciones.md)
  §6, donde `ADR-025` designa el de **apelación** (registro narrado), no el de RAG.
- El `adr/ADR-026` (embeddings Gemini) razona su número afirmando que "001–025 ya están usados", lo
  que mezcla ambas series.

## Regla vigente (adoptada en este registro)

Se conservan **dos series namespaced** (no se renombra ningún ADR, para no romper citas ni historia):

1. La **identidad** de un ADR es el par **serie + número**: `ADR-025` (**carpeta `adr/`**) ≠ `ADR-025`
   (**registro narrado**).
2. Toda referencia **cruzada** debe **calificar la serie** cuando el número sea 021–026:
   "`ADR-025` (carpeta `adr/`)" o "`ADR-025` (registro narrado)".
3. Los ADR nuevos con **archivo formal** en `adr/` continúan desde el **máximo usado en cualquiera de
   las dos series** (hoy 026; el próximo es 027).
4. Renumerar (unificar en una sola secuencia) queda **fuera** de este registro: es una decisión de
   gobierno que exige actualizar todas las citas del repo; se propone y se difiere.

## Documentos corregidos en este registro

- `adr/ADR-025-arquitectura-doble-implementacion-rag.md`: el bloque **Numeración** ahora desambigua
  contra los `ADR-024`/`ADR-025` del registro narrado.
- `01-fuentes-de-verdad-y-convenciones.md` §6: la cita de `ADR-025` (apelación) queda calificada como
  "(registro narrado)".

## Fuentes / precedencia

- [`01-fuentes-de-verdad-y-convenciones.md`](../00-gobierno-y-evolucion/01-fuentes-de-verdad-y-convenciones.md)
  (§1: los ADR son fuente de prioridad 3) y
  [`00-gobierno-y-evolucion/README.md`](../00-gobierno-y-evolucion/README.md) (nota de numeración de
  `ADR-021`).

## Responsable / evidencia

- Redacción y corrección: revisión de documentación 2026-10-13.
- Evidencia: los encabezados de los ADR en las dos series y la cita de
  `01-fuentes-de-verdad-y-convenciones.md` §6.
- **Pendiente:** decisión de gobierno sobre si se unifica a una sola secuencia (renumerando citas) o
  se mantiene el esquema namespaced de arriba.
