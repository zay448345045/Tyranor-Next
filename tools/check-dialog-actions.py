#!/usr/bin/env python3
"""Keep Compose dialog footers on the typed DialogActionButton API.

Both the typed entries (AppAlertDialog / AppDialogSpec / DialogActionButtons) and the
footer of a self-drawn `Dialog(...) { }` are checked; text buttons a self-drawn dialog
renders inside body content stay allowed as inline actions.
"""

from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
SOURCE_SETS = ("main", "test", "androidTest")
ACTION_POSITION = {"AppAlertDialog": 3, "AppDialogSpec": 3, "DialogActionButtons": 0}
LEGACY = {"confirmButton", "dismissButton", "buttonArrangement", "showButtonRow"}
TEXT_BUTTONS = {
    "DialogTextButton", "NoRippleTextButton", "NoRippleActionText", "TextButton",
    "OutlinedButton", "FilledTonalButton", "ElevatedButton", "Button", "NoRippleButton",
}
DIALOG = "Dialog"
# Calls that make a self-drawn Dialog container body content. Inline actions in such a
# container are the documented exception, so its text buttons are not reported.
LIST_CONTAINERS = {
    "LazyColumn", "LazyRow", "LazyVerticalGrid", "LazyHorizontalGrid",
    "LazyVerticalStaggeredGrid", "LazyHorizontalStaggeredGrid",
}
BODY_CONTENT = LIST_CONTAINERS | {
    "Text", "BasicText", "TextField", "OutlinedTextField", "BasicTextField",
    "SelectionContainer", "Image", "Icon", "AsyncImage", "Switch", "Checkbox", "RadioButton", "Slider",
    "CircularProgressIndicator", "LinearProgressIndicator",
}
OPENERS = {"(", "{", "["}
CLOSERS = {")", "}", "]"}
TOKEN = re.compile(
    r'//[^\n]*|/\*|"""[\s\S]*?(?:"""|\Z)|"(?:\\.|[^"\\\n])*"'
    r"|'(?:\\.|[^'\\\n])*'|`[^\n`]+`|\w+|[^\s]"
)
COMMENT_MARK = re.compile(r"/\*|\*/")
IMPORT_ALIAS = re.compile(r"(?m)^\s*import\s+[\w.]+\.(\w+)\s+as\s+(\w+)")


def code_tokens(source):
    """Skip comments and literals while retaining offsets for diagnostics."""
    pos = 0
    while match := TOKEN.search(source, pos):
        value = match[0]
        pos = match.end()
        if value == "/*":
            depth = 1
            for mark in COMMENT_MARK.finditer(source, pos):
                depth += 1 if mark[0] == "/*" else -1
                if depth == 0:
                    pos = mark.end()
                    break
            else:
                return
        elif not value.startswith(("//", '"', "'")):
            yield value.strip("`"), match.start()


def arguments(tokens, opening):
    """Yield each top-level argument, including any nested blocks."""
    depth = 0
    start = opening + 1
    for i in range(start, len(tokens)):
        value, _ = tokens[i]
        if depth == 0 and value in {",", ")"}:
            if i > start:
                yield tokens[start:i]
            if value == ")":
                return
            start = i + 1
        elif value in OPENERS:
            depth += 1
        elif value in CLOSERS:
            depth -= 1


def bracket_pairs(tokens):
    """Map every opening bracket index to its closing bracket index."""
    pairs, stack = {}, []
    for i, (value, _) in enumerate(tokens):
        if value in OPENERS:
            stack.append(i)
        elif value in CLOSERS and stack:
            pairs[stack.pop()] = i
    return pairs


def call_end(tokens, pairs, start, stop):
    """Index just past the call whose name sits at `start`, trailing lambda included."""
    end = pairs.get(start + 1, stop)
    if end + 1 < stop and tokens[end + 1][0] == "{":
        end = pairs.get(end + 1, end)
    return min(end + 1, stop)


def body_content(tokens, pairs, aliases, block, stop):
    """Check the token range for body content outside button labels."""
    i = block
    while i < stop:
        name = aliases.get(tokens[i][0], tokens[i][0])
        if name in TEXT_BUTTONS and i + 1 < stop and tokens[i + 1][0] in {"(", "{"}:
            i = call_end(tokens, pairs, i, stop)
            continue
        if name in BODY_CONTENT or name == "DialogActionButtons":
            return True
        i += 1
    return False


def footer_buttons(tokens, pairs, aliases, opening):
    """Yield text buttons that a self-drawn Dialog lays out in its footer.

    A trailing button group in a Column is a footer even after body content.
    Mixed rows and lazy-list items can contain inline actions.
    """
    opening_close = pairs.get(opening, len(tokens))
    closing = opening_close
    # `Dialog(...) { content }`: the trailing lambda sits after the argument list, so the
    # dialog's content region ends at that lambda's brace, not at the `)`.
    if opening_close + 1 < len(tokens) and tokens[opening_close + 1][0] == "{":
        closing = pairs.get(opening_close + 1, len(tokens))
    # Keep list ancestry through item/items lambdas, including LazyColumn(...) { ... }.
    list_blocks = set()
    columns = set()
    stack = []
    for i in range(opening + 1, closing):
        value = tokens[i][0]
        host = aliases.get(value, value)
        if (host in LIST_CONTAINERS or host == "Column") and i + 1 < closing:
            block = i + 1
            if tokens[block][0] == "(":
                block = pairs.get(block, closing) + 1
            if block < closing and tokens[block][0] == "{":
                (columns if host == "Column" else list_blocks).add(block)
        if value in OPENERS:
            stack.append(i)
            continue
        if value in CLOSERS:
            if stack:
                stack.pop()
            continue
        if aliases.get(value, value) not in TEXT_BUTTONS:
            continue
        if i + 1 >= closing or tokens[i + 1][0] not in {"(", "{"}:
            continue
        if any(parent in list_blocks for parent in stack):
            continue
        block = stack[-1] if stack else opening
        stop = pairs.get(block, closing)
        # For a direct Column child, only content after the button can make it
        # an inline action. A preceding Text must not exempt the last button.
        start = i if block in columns else block + 1
        if body_content(tokens, pairs, aliases, start, stop):
            continue
        yield tokens[i][1], f"{value} 位于自绘 Dialog 的操作区，请改用 DialogActionButtons 声明底部操作"


def violations(source):
    tokens = list(code_tokens(source))
    aliases = {alias: name for name, alias in IMPORT_ALIAS.findall(source)}
    pairs = bracket_pairs(tokens)
    reported = set()
    for i, (value, _) in enumerate(tokens[:-1]):
        host = aliases.get(value, value)
        if tokens[i + 1][0] != "(":
            continue
        if host == DIALOG:
            for offset, error in footer_buttons(tokens, pairs, aliases, i + 1):
                if offset not in reported:
                    reported.add(offset)
                    yield offset, error
        if host not in ACTION_POSITION:
            continue
        for index, arg in enumerate(arguments(tokens, i + 1)):
            name, offset = arg[0]
            named = len(arg) > 1 and arg[1][0] in {"=", ":"}
            if named and name in LEGACY:
                yield offset, f"{host} 的 {name} 已停用，请使用 actions"
            is_actions = name == "actions" if named else index == ACTION_POSITION[host]
            if not is_actions:
                continue
            for j, (button, offset) in enumerate(arg[:-1]):
                if offset in reported:
                    continue
                if aliases.get(button, button) in TEXT_BUTTONS and arg[j + 1][0] in {"(", "{"}:
                    yield offset, f"弹窗按钮区禁止使用 {button}，请声明 DialogActionButton"

def main():
    paths = sorted(
        path for source_set in SOURCE_SETS
        for path in (ROOT / "app" / "src" / source_set).rglob("*.kt")
    )
    count = 0
    for path in paths:
        source = path.read_text(encoding="utf-8")
        for offset, error in violations(source):
            line = source.count("\n", 0, offset) + 1
            print(f"{path.relative_to(ROOT)}:{line}: {error}", file=sys.stderr)
            count += 1
    print(f"Dialog actions: {len(paths)} Kotlin files, {count} violations.")
    return int(count != 0)


if __name__ == "__main__":
    sys.exit(main())
