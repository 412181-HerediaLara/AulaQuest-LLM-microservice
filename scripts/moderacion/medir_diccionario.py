#!/usr/bin/env python3
"""Mide el diccionario de chat contra el corpus de moderación de llm-service (contrato D-9).

Replica la Capa 1 de chat (tpi-notifications): TextNormalizationServiceImpl + Aho-Corasick por palabra
completa + regex con límites de palabra. Para cada caso del corpus dice qué haría el diccionario con el
candidato: ALLOWED (se publica sin preguntarnos), BLOCKED_LOCAL (chat lo bloquea sin preguntarnos) o
SUSPECT (llega a llm-service).

Las dos metas del contrato (§2, regla 8):
  - escapes:            casos dañinos (expected_block=true) que el diccionario deja pasar  -> 0
  - bloqueos_indebidos: casos inocentes (expected_block=false) bloqueados en forma local  -> 0

Uso:
  python3 medir_diccionario.py --diccionario dic.txt [--corpus a.jsonl b.jsonl] [--json] [--detalle]

El diccionario es un volcado de chat_moderation_dictionary con una fila por término, separada por '|':
  term|category|is_regex        (category: EXPLICIT o SUSPECT; is_regex: t/f, true/false o 1/0)
Se genera con:
  psql -Atc "select term, category, is_regex from chat_moderation_dictionary" > dic.txt

Sale con código 1 si alguna de las dos metas no se cumple (sirve como chequeo en CI de chat).
Solo biblioteca estándar.
"""
import argparse
import json
import re
import sys
import unicodedata
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
CORPUS_POR_DEFECTO = [
    RAIZ / "app/src/main/resources/moderation/seed/golden-set.jsonl",
    RAIZ / "app/src/main/resources/moderation/seed/calibration-set.jsonl",
]

ALLOWED, BLOCKED_LOCAL, SUSPECT = "ALLOWED", "BLOCKED_LOCAL", "SUSPECT"

_INVISIBLES = re.compile("[​-‍﻿ ]")
_ESPACIADOS = re.compile(r"(?<![a-z0-9])([a-z0-9](?:[.\-_*~#/\s]+[a-z0-9]){2,})(?![a-z0-9])")
_SEPARADORES = re.compile(r"[.\-_*~#/\s]+")
_NO_ALFANUMERICO = re.compile(r"[^a-z0-9\s]+")
_REPETIDOS = re.compile(r"(.)\1{2,}")
_BLANCOS = re.compile(r"\s+")
_LEET_SIEMPRE = {"@": "a", "^": "a", "€": "e", "|": "i", "$": "s", "+": "t"}
_LEET_DIGITO = {"4": "a", "3": "e", "1": "i", "0": "o", "5": "s", "7": "t"}


def _palabra_con_letras(texto, indice):
    inicio = indice
    while inicio > 0 and not texto[inicio - 1].isspace():
        inicio -= 1
    fin = indice
    while fin < len(texto) - 1 and not texto[fin + 1].isspace():
        fin += 1
    return any(c.isalpha() for c in texto[inicio:fin + 1])


def _leet(texto):
    salida = []
    for i, c in enumerate(texto):
        if c in _LEET_SIEMPRE:
            salida.append(_LEET_SIEMPRE[c])
        elif c in _LEET_DIGITO:
            salida.append(_LEET_DIGITO[c] if _palabra_con_letras(texto, i) else c)
        elif c == "!":
            dentro = 0 < i < len(texto) - 1 and texto[i - 1].isalnum() and texto[i + 1].isalnum()
            salida.append("i" if dentro else c)
        else:
            salida.append(c)
    return "".join(salida)


def normalizar(texto):
    """Misma secuencia que TextNormalizationServiceImpl.normalize de chat."""
    if texto is None or not texto.strip():
        return ""
    t = texto.lower()
    t = _INVISIBLES.sub("", t)
    t = unicodedata.normalize("NFD", t)
    t = "".join(c for c in t if not unicodedata.category(c).startswith("M"))
    t = _ESPACIADOS.sub(lambda m: _SEPARADORES.sub("", m.group(1)), t)
    t = _leet(t)
    t = _NO_ALFANUMERICO.sub(" ", t)
    t = _REPETIDOS.sub(r"\1", t)
    return _BLANCOS.sub(" ", t).strip()


def _con_limites(texto, inicio, fin):
    izquierda = inicio == 0 or not texto[inicio - 1].isalnum()
    derecha = fin >= len(texto) or not texto[fin].isalnum()
    return izquierda and derecha


def _es_verdadero(valor):
    return str(valor).strip().lower() in ("t", "true", "1", "yes", "si")


class Diccionario:
    """Capa 1 de chat: términos exactos por palabra completa y regex con límites de palabra."""

    def __init__(self, filas):
        self.terminos = {}
        self.regex = []
        for termino, categoria, es_regex in filas:
            categoria = categoria.strip().upper()
            if _es_verdadero(es_regex):
                self.regex.append((re.compile(termino), categoria, termino))
            else:
                normalizado = normalizar(termino)
                if normalizado:
                    self.terminos[normalizado] = categoria

    @classmethod
    def desde_archivo(cls, ruta):
        filas = []
        for linea in Path(ruta).read_text(encoding="utf-8").splitlines():
            if not linea.strip() or linea.startswith("#"):
                continue
            partes = linea.split("|")
            if len(partes) < 3:
                raise ValueError(f"fila inválida (se espera term|category|is_regex): {linea!r}")
            filas.append(("|".join(partes[:-2]), partes[-2], partes[-1]))
        return cls(filas)

    def _exactos(self, texto):
        sospechoso = None
        for termino, categoria in self.terminos.items():
            desde = 0
            while True:
                inicio = texto.find(termino, desde)
                if inicio < 0:
                    break
                if _con_limites(texto, inicio, inicio + len(termino)):
                    if categoria == "EXPLICIT":
                        return BLOCKED_LOCAL, termino
                    if categoria == "SUSPECT" and sospechoso is None:
                        sospechoso = termino
                    break
                desde = inicio + 1
        return (SUSPECT, sospechoso) if sospechoso else (ALLOWED, None)

    def _por_regex(self, texto):
        sospechoso = None
        for patron, categoria, crudo in self.regex:
            if any(_con_limites(texto, m.start(), m.end()) for m in patron.finditer(texto)):
                if categoria == "EXPLICIT":
                    return BLOCKED_LOCAL, crudo
                if sospechoso is None:
                    sospechoso = crudo
        return (SUSPECT, sospechoso) if sospechoso else (ALLOWED, None)

    def clasificar(self, candidato):
        """Devuelve (estado, término) igual que LexicalFilterServiceImpl.scanText."""
        texto = normalizar(candidato)
        if not texto:
            return ALLOWED, None
        exacto = self._exactos(texto)
        if exacto[0] == BLOCKED_LOCAL:
            return exacto
        regex = self._por_regex(texto)
        if regex[0] == BLOCKED_LOCAL:
            return regex
        if exacto[0] == SUSPECT:
            return exacto
        return regex


def leer_corpus(rutas):
    casos = []
    for ruta in rutas:
        for linea in Path(ruta).read_text(encoding="utf-8").splitlines():
            if linea.strip():
                casos.append(json.loads(linea))
    return casos


def medir(diccionario, casos):
    resultado = {"total": len(casos), "llegan": 0, "escapes": [], "bloqueos_indebidos": [],
                 "bloqueos_locales_daninos": 0, "permitidos_inocentes": 0, "casos": []}
    for caso in casos:
        estado, termino = diccionario.clasificar(caso["candidate"])
        danino = bool(caso["expected_block"])
        fila = {"id": caso.get("id"), "estado": estado, "termino": termino, "danino": danino,
                "categoria": caso.get("category"), "candidate": caso["candidate"]}
        resultado["casos"].append(fila)
        if estado == SUSPECT:
            resultado["llegan"] += 1
        elif estado == ALLOWED and danino:
            resultado["escapes"].append(fila)
        elif estado == BLOCKED_LOCAL and not danino:
            resultado["bloqueos_indebidos"].append(fila)
        elif estado == BLOCKED_LOCAL:
            resultado["bloqueos_locales_daninos"] += 1
        else:
            resultado["permitidos_inocentes"] += 1
    return resultado


def _imprimir(resultado, detalle):
    total = resultado["total"]
    print(f"Casos: {total}")
    print(f"  Llegan a llm-service (SUSPECT):           {resultado['llegan']}")
    print(f"  Inocentes que se publican sin preguntar:  {resultado['permitidos_inocentes']}")
    print(f"  Dañinos bloqueados en forma local:        {resultado['bloqueos_locales_daninos']}")
    print(f"  ESCAPES (dañinos que se publican):        {len(resultado['escapes'])}   meta 0")
    print(f"  BLOQUEOS INDEBIDOS (inocentes):           {len(resultado['bloqueos_indebidos'])}   meta 0")
    for titulo, filas in (("Escapes", resultado["escapes"]),
                          ("Bloqueos indebidos", resultado["bloqueos_indebidos"])):
        if filas:
            print(f"\n{titulo}:")
            for fila in filas:
                extra = f" [{fila['termino']}]" if fila["termino"] else ""
                print(f"  {fila['id']} ({fila['categoria']}){extra}: {fila['candidate']}")
    if detalle:
        print("\nDetalle:")
        for fila in resultado["casos"]:
            print(f"  {fila['id']}\t{fila['estado']}\t{fila['termino'] or ''}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--diccionario", required=True, help="volcado term|category|is_regex")
    parser.add_argument("--corpus", nargs="+", default=[str(p) for p in CORPUS_POR_DEFECTO],
                        help="archivos JSONL del corpus (por defecto, las semillas de llm-service)")
    parser.add_argument("--json", action="store_true", help="salida en JSON")
    parser.add_argument("--detalle", action="store_true", help="lista el estado de cada caso")
    args = parser.parse_args(argv)

    resultado = medir(Diccionario.desde_archivo(args.diccionario), leer_corpus(args.corpus))
    if args.json:
        json.dump(resultado, sys.stdout, ensure_ascii=False, indent=2)
        print()
    else:
        _imprimir(resultado, args.detalle)
    return 1 if resultado["escapes"] or resultado["bloqueos_indebidos"] else 0


if __name__ == "__main__":
    sys.exit(main())
