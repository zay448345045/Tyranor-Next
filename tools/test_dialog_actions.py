#!/usr/bin/env python3
"""Regression cases for self-drawn dialog footers and inline body actions."""
from pathlib import Path
from runpy import run_path
import unittest

violations = run_path(str(Path(__file__).with_name("check-dialog-actions.py")))["violations"]


class DialogActionsTest(unittest.TestCase):
    def check_dialog(self, content, expected):
        source = "Dialog(onDismissRequest = dismiss) { " + content + " }"
        errors = list(violations(source))
        self.assertEqual(len(errors), expected, errors)

    def test_footer_after_body(self):
        self.check_dialog("Column { Text(body); NoRippleTextButton(text = closeText, onClick = dismiss) }", 1)

    def test_footer_after_divider(self):
        self.check_dialog("Column(Modifier) { HorizontalDivider(); TextButton(onClick = dismiss) { Text(label) } }", 1)

    def test_inline_row(self):
        self.check_dialog("Column { Row { Text(body); NoRippleTextButton(onClick = retry) } }", 0)

    def test_inline_list_item(self):
        self.check_dialog("LazyColumn { item { NoRippleTextButton(onClick = retry) } }", 0)

    def test_inline_action_before_typed_footer(self):
        self.check_dialog("Column { Text(body); NoRippleTextButton(onClick = retry); DialogActionButtons(actions) }", 0)


if __name__ == "__main__":
    unittest.main()
