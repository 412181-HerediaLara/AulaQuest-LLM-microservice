#!/usr/bin/env python3
"""List Spring MVC mappings in app/src/main/java as method, full path, controller, line TSV.

Supports literal and app.api.private-path/public-path placeholders (including their
Spring default-value form), class-level @RequestMapping arrays and value/path aliases,
and the standard HTTP mapping annotations including @RequestMapping(method=...).
It scans Java source text rather than compiling it: composed/custom annotations,
conditional/property-specific mapping behavior, Java constants, and sophisticated
annotation expressions are outside scope. Unresolved mapping annotations are counted
on stderr; an unresolved class mapping prevents resolving that controller's methods.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA_ROOT = ROOT / "app/src/main/java"
ANNOTATION = re.compile(r"@(RestController|RequestMapping|GetMapping|PostMapping|PutMapping|DeleteMapping|PatchMapping)\b")
STRING = re.compile(r'"((?:\\.|[^"\\])*)"')
METHODS = {"GetMapping": ["GET"], "PostMapping": ["POST"], "PutMapping": ["PUT"],
           "DeleteMapping": ["DELETE"], "PatchMapping": ["PATCH"]}
PROP = {"app.api.private-path": "/api/llm", "app.api.public-path": "/api/llm/public"}


def resolve(value: str) -> str | None:
    value = value.strip()
    value = re.sub(r"\$\{([^}:]+)(?::([^}]*))?}", lambda m: PROP.get(m.group(1), m.group(2) or "\0"), value)
    if "\0" in value:
        return None
    return value


def annotation_args(source: str, start: int) -> tuple[str, int]:
    i = start
    while i < len(source) and source[i].isspace():
        i += 1
    if i >= len(source) or source[i] != "(":
        return "", i
    depth, quote, escaped = 0, False, False
    for j in range(i, len(source)):
        c = source[j]
        if quote:
            if escaped:
                escaped = False
            elif c == "\\":
                escaped = True
            elif c == '"':
                quote = False
        elif c == '"':
            quote = True
        elif c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return source[i + 1:j], j + 1
    return source[i + 1:], len(source)


def values(args: str) -> tuple[list[str], bool]:
    path_args = re.sub(r"\b(?:params|headers|consumes|produces|method)\s*=\s*(?:\{[^}]*\}|\"[^\"]*\")", "", args)
    if "+" in path_args and not path_args.lstrip().startswith("{"):
        pieces = STRING.findall(path_args)
        if pieces:
            resolved = [resolve(x.replace(r'\"', '"').replace(r'\\', '\\')) for x in pieces]
            if all(x is not None for x in resolved):
                return ["".join(resolved)], True
    found = STRING.findall(path_args)
    # A bare string or array, or value/path named string values.
    explicit = bool(found)
    result = [resolve(x.replace(r'\"', '"').replace(r'\\', '\\')) for x in found]
    return [x for x in result if x is not None], explicit and all(x is not None for x in result)


def join(base: str, tail: str) -> str:
    return "/" + "/".join(part.strip("/") for part in (base, tail) if part.strip("/"))


def without_java_comments(source: str) -> str:
    """Mask comments while preserving offsets and quoted annotation values."""
    out = list(source)
    i = 0
    quote = False
    escaped = False
    while i < len(source):
        char = source[i]
        if quote:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == '"':
                quote = False
            i += 1
            continue
        if char == '"':
            quote = True
            i += 1
            continue
        if source.startswith("//", i):
            end = source.find("\n", i)
            end = len(source) if end < 0 else end
            for pos in range(i, end):
                out[pos] = " "
            i = end
            continue
        if source.startswith("/*", i):
            end = source.find("*/", i + 2)
            end = len(source) if end < 0 else end + 2
            for pos in range(i, end):
                if out[pos] != "\n":
                    out[pos] = " "
            i = end
            continue
        i += 1
    return "".join(out)


def main() -> int:
    rows: list[tuple[str, str, str, int]] = []
    unresolved = 0
    for file in sorted(JAVA_ROOT.rglob("*.java")):
        text = file.read_text(encoding="utf-8")
        code = without_java_comments(text)
        matches = list(ANNOTATION.finditer(code))
        if not any(m.group(1) == "RestController" for m in matches):
            continue
        controller = file.stem
        class_base: list[str] = [""]
        class_pos_match = re.search(r"\b(class|record)\s+\w+", code)
        class_pos = class_pos_match.start() if class_pos_match else len(text)
        class_mapping_found = False
        for idx, m in enumerate(matches):
            if m.group(1) != "RequestMapping" or m.start() > class_pos:
                continue
            args, end = annotation_args(text, m.end())
            vals, ok = values(args)
            if not args.strip():
                vals, ok = [""], True
            if not ok:
                unresolved += 1
                class_base = []
            else:
                class_base = vals
            class_mapping_found = True
            break
        if not class_mapping_found:
            class_base = [""]
        if not class_base:
            # Avoid guessing individual routes when their controller prefix is unresolved.
            unresolved += sum(1 for m in matches if m.group(1) in METHODS or m.group(1) == "RequestMapping")
            continue
        for m in matches:
            kind = m.group(1)
            if kind == "RestController":
                continue
            if kind == "RequestMapping" and m.start() < class_pos:
                continue
            if kind not in METHODS and kind != "RequestMapping":
                continue
            args, end = annotation_args(text, m.end())
            paths, ok = values(args)
            if not args.strip():
                paths, ok = [""], True
            if not ok:
                unresolved += 1
                continue
            methods = METHODS.get(kind, [])
            if kind == "RequestMapping":
                mm = re.search(r"\bmethod\s*=\s*\{?([^}]+)\}?", args)
                if mm:
                    methods = re.findall(r"RequestMethod\.(GET|POST|PUT|DELETE|PATCH|HEAD|OPTIONS|TRACE)", mm.group(1))
                else:
                    methods = ["*" ]
            line = text.count("\n", 0, m.start()) + 1
            for base in class_base:
                for path in paths:
                    for method in methods:
                        rows.append((method, join(base, path), controller, line))
    # Spring treats repeated literal/placeholder aliases on one annotation as one effective mapping.
    rows = list(dict.fromkeys(rows))
    print("method\tfull_path\tcontroller\tline")
    for row in rows:
        print("\t".join(map(str, row)))
    print(f"# operations={len(rows)} unresolved_mappings={unresolved}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
