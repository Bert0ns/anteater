"""What a file's folder says about where the image came from."""

from collections.abc import Iterable
from pathlib import Path

_MESSAGING_FOLDERS = {
    "whatsapp",
    "com.whatsapp",
    "whatsapp business",
    "com.whatsapp.w4b",
    "telegram",
    "org.telegram.messenger",
    "com.instagram.android",
    "messenger",
    "com.facebook.orca",
    "signal",
    "org.thoughtcrime.securesms",
}
"""Folder names used by messaging apps, lowercase, in their old and Android 11+ locations."""


def is_camera_folder(path: Path) -> bool:
    return any(part.lower() == "dcim" for part in path.parent.parts)


def is_messaging_folder(path: Path) -> bool:
    return any(part.lower() in _MESSAGING_FOLDERS for part in path.parent.parts)


def is_sticker_folder(path: Path) -> bool:
    """A messaging app's sticker folder, such as WhatsApp's "WhatsApp Stickers" and "WhatsApp
    Backup Excluded Stickers"."""
    return is_messaging_folder(path) and any(
        part.lower().endswith("stickers") for part in path.parent.parts
    )


def is_excluded(path: Path, excluded: Iterable[Path]) -> bool:
    """The user excluded a folder of the path (docs/design.md, section 6.3): subfolders count."""
    return any(path.is_relative_to(folder) for folder in excluded)


HIDDEN_RULES = ("whatsapp_databases", "whatsapp_backups", "whatsapp_sticker_backups", "dot_folders")
"""The preset rules that hide a file from the file lists and counts, by id (docs/design.md, section
4). The app's Settings has a switch for each."""

_WHATSAPP_FOLDERS = (
    "android/media/com.whatsapp/whatsapp",
    "android/media/com.whatsapp.w4b/whatsapp business",
    "whatsapp",
    "whatsapp business",
)
"""WhatsApp's and WhatsApp Business's folders, lowercase, relative to a volume's root: the
Android 11+ location and the legacy one."""

_WHATSAPP_RULE_FOLDERS = {
    "whatsapp_databases": ("databases",),
    "whatsapp_backups": ("backups",),
    "whatsapp_sticker_backups": (
        "media/whatsapp backup excluded stickers",
        "media/whatsapp business backup excluded stickers",
    ),
}
"""The folders a WhatsApp rule hides, lowercase, relative to one of the WhatsApp folders."""


def _folders_under_root(path: Path, roots: Iterable[Path]) -> list[str] | None:
    """The lowercase names of the folders between the deepest root that holds the path and the file,
    or None when no root holds it."""
    holding = [root for root in roots if path.is_relative_to(root)]
    if not holding:
        return None
    root = max(holding, key=lambda root: len(root.parts))
    return [part.lower() for part in path.relative_to(root).parts[:-1]]


def hidden_rules(path: Path, roots: Iterable[Path]) -> list[str]:
    """The ids of the preset rules that match the path, in the order of HIDDEN_RULES.

    A rule matches the path relative to the root of its volume, on whole folder names, ignoring
    case, and covers the subfolders. No rule matches by package name (docs/design.md, section 4).
    """
    folders = _folders_under_root(path, roots)
    if folders is None:
        return []
    matched = []
    for rule in HIDDEN_RULES:
        if rule == "dot_folders":
            hit = any(folder.startswith(".") for folder in folders)
        else:
            hit = any(
                folders[: len(parts)] == parts
                for base in _WHATSAPP_FOLDERS
                for parts in (
                    f"{base}/{wanted}".split("/") for wanted in _WHATSAPP_RULE_FOLDERS[rule]
                )
            )
        if hit:
            matched.append(rule)
    return matched


def is_hidden(path: Path, roots: Iterable[Path], shown: Iterable[str] = ()) -> bool:
    """A preset rule hides the path and the user has not turned it off. `shown` holds the ids of the
    rules the user turned off; an id that is no rule is ignored."""
    shown = set(shown)
    return any(rule not in shown for rule in hidden_rules(path, roots))
