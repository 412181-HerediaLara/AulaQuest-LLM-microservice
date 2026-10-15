import importlib.util
import unittest
from pathlib import Path


MODULE_PATH = Path(__file__).with_name("list-llm-endpoints.py")
SPEC = importlib.util.spec_from_file_location("list_llm_endpoints", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class JavaCommentMaskingTest(unittest.TestCase):
    def test_masks_fake_annotations_and_class_words_but_keeps_strings(self):
        source = '''/** this class handles {@code @GetMapping("/fake")} */
@RequestMapping("/real")
class RealController {
  String text = "// @PostMapping is text";
  // @GetMapping("/comment")
  @GetMapping("/actual")
  void run() {}
}
'''

        masked = MODULE.without_java_comments(source)

        self.assertNotIn('@GetMapping("/fake")', masked)
        self.assertNotIn('@GetMapping("/comment")', masked)
        self.assertIn('@RequestMapping("/real")', masked)
        self.assertIn('@GetMapping("/actual")', masked)
        self.assertIn('"// @PostMapping is text"', masked)
        self.assertEqual(source.index("class RealController"), masked.index("class RealController"))


if __name__ == "__main__":
    unittest.main()
