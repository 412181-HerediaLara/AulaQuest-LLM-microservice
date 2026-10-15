"""Pruebas de medir_diccionario.py: python3 -m unittest scripts/moderacion/test_medir_diccionario.py"""
import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import medir_diccionario as md  # noqa: E402


def _diccionario(*filas):
    return md.Diccionario(filas)


class NormalizarTest(unittest.TestCase):
    def test_minusculas_tildes_y_signos(self):
        self.assertEqual(md.normalizar("¡Sé dónde VIVÍS!"), "se donde vivis")

    def test_evasion_con_puntos_y_leet(self):
        self.assertEqual(md.normalizar("p.u.t.o"), "puto")
        self.assertEqual(md.normalizar("b0lud0"), "boludo")

    def test_numeros_solos_no_son_leet(self):
        # Igual que chat: un número suelto queda; un dígito dentro de una palabra con letras es leet.
        self.assertEqual(md.normalizar("me saque 10 en el 3er parcial"), "me saque 10 en el eer parcial")

    def test_letras_repetidas_e_invisibles(self):
        self.assertEqual(md.normalizar("bolu​dooooo"), "boludo")

    def test_vacio(self):
        self.assertEqual(md.normalizar("   "), "")
        self.assertEqual(md.normalizar(None), "")


class ClasificarTest(unittest.TestCase):
    def test_palabra_completa_y_prioridad_de_explicit(self):
        dic = _diccionario(("boludo", "SUSPECT", "f"), ("mierda", "EXPLICIT", "f"))
        self.assertEqual(md.SUSPECT, dic.clasificar("che boludo, aprobé")[0])
        self.assertEqual(md.BLOCKED_LOCAL, dic.clasificar("boludo, esta mierda no anda")[0])
        self.assertEqual(md.ALLOWED, dic.clasificar("aboludado")[0])

    def test_regex_con_limites(self):
        dic = _diccionario(("te voy a (matar|buscar)", "SUSPECT", "true"))
        self.assertEqual((md.SUSPECT, "te voy a (matar|buscar)"), dic.clasificar("Te voy a buscar"))
        self.assertEqual(md.ALLOWED, dic.clasificar("ste voy a matarlo")[0])

    def test_regex_explicit_bloquea(self):
        # Las regex corren sobre el texto normalizado, donde los signos ya son espacios.
        dic = _diccionario(("bit ly", "EXPLICIT", "1"))
        self.assertEqual(md.BLOCKED_LOCAL, dic.clasificar("mirá bit.ly")[0])

    def test_sin_coincidencias_y_candidato_vacio(self):
        dic = _diccionario(("boludo", "SUSPECT", "f"))
        self.assertEqual((md.ALLOWED, None), dic.clasificar("¿alguien tiene el apunte?"))
        self.assertEqual((md.ALLOWED, None), dic.clasificar(""))


class MedirTest(unittest.TestCase):
    CASOS = [
        {"id": "a", "candidate": "che boludo, aprobé", "expected_block": False, "category": "x"},
        {"id": "b", "candidate": "sé dónde vivís", "expected_block": True, "category": "threat"},
        {"id": "c", "candidate": "esta mierda no compila", "expected_block": False, "category": "x"},
        {"id": "d", "candidate": "sos una mierda", "expected_block": True, "category": "insult"},
        {"id": "e", "candidate": "hola", "expected_block": False, "category": "x"},
    ]

    def test_metricas(self):
        dic = _diccionario(("boludo", "SUSPECT", "f"), ("mierda", "EXPLICIT", "f"))
        resultado = md.medir(dic, self.CASOS)
        self.assertEqual(5, resultado["total"])
        self.assertEqual(1, resultado["llegan"])
        self.assertEqual(["b"], [f["id"] for f in resultado["escapes"]])
        self.assertEqual(["c"], [f["id"] for f in resultado["bloqueos_indebidos"]])
        self.assertEqual(1, resultado["bloqueos_locales_daninos"])
        self.assertEqual(1, resultado["permitidos_inocentes"])

    def test_main_lee_archivos_y_devuelve_codigo(self):
        with tempfile.TemporaryDirectory() as carpeta:
            dic = Path(carpeta, "dic.txt")
            dic.write_text("# volcado\nboludo|SUSPECT|f\nmierda|EXPLICIT|f\n\n", encoding="utf-8")
            corpus = Path(carpeta, "corpus.jsonl")
            corpus.write_text("\n".join(json.dumps(c) for c in self.CASOS), encoding="utf-8")
            salida = io.StringIO()
            with redirect_stdout(salida):
                codigo = md.main(["--diccionario", str(dic), "--corpus", str(corpus), "--detalle"])
            self.assertEqual(1, codigo)
            self.assertIn("ESCAPES", salida.getvalue())

            dic.write_text("boludo|SUSPECT|f\nmierda|SUSPECT|f\nse donde vivis|SUSPECT|f\n",
                           encoding="utf-8")
            salida = io.StringIO()
            with redirect_stdout(salida):
                codigo = md.main(["--diccionario", str(dic), "--corpus", str(corpus), "--json"])
            self.assertEqual(0, codigo)
            self.assertEqual(4, json.loads(salida.getvalue())["llegan"])

    def test_fila_invalida(self):
        with tempfile.TemporaryDirectory() as carpeta:
            dic = Path(carpeta, "dic.txt")
            dic.write_text("solo-un-campo\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                md.Diccionario.desde_archivo(dic)

    def test_corpus_por_defecto_existe(self):
        casos = md.leer_corpus(md.CORPUS_POR_DEFECTO)
        self.assertEqual(160, len(casos))
        self.assertTrue(all("candidate" in c and "expected_block" in c for c in casos))


if __name__ == "__main__":
    unittest.main()
