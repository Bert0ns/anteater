from pathlib import Path

import pytest

from anteater_lab.folders import HIDDEN_RULES, hidden_rules, is_hidden

ROOT = Path("/storage/emulated/0")
CARD = Path("/storage/1234-ABCD")
ROOTS = [ROOT, CARD]


def rules(path: str) -> list[str]:
    return hidden_rules(Path(path), ROOTS)


def test_the_rules_are_the_four_of_the_design():
    assert HIDDEN_RULES == (
        "whatsapp_databases",
        "whatsapp_backups",
        "whatsapp_sticker_backups",
        "dot_folders",
    )


@pytest.mark.parametrize(
    "folder",
    [
        "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Backup Excluded Stickers",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Backup Excluded Stickers",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/"
        "WhatsApp Business Backup Excluded Stickers",
        "WhatsApp/Media/WhatsApp Backup Excluded Stickers",
        "WhatsApp Business/Media/WhatsApp Business Backup Excluded Stickers",
    ],
)
def test_whatsapp_sticker_backups(folder):
    assert rules(f"{ROOT}/{folder}/STK-1.webp") == ["whatsapp_sticker_backups"]


def test_only_the_excluded_stickers_folder_under_media_is_a_sticker_backup():
    base = "/storage/emulated/0/WhatsApp"
    assert rules(f"{base}/Media/WhatsApp Stickers/a.webp") == []
    assert rules(f"{base}/WhatsApp Backup Excluded Stickers/a.webp") == []


def test_whatsapp_databases_and_backups_under_android_media():
    base = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp"
    assert rules(f"{base}/Databases/msgstore.db.crypt14") == ["whatsapp_databases"]
    assert rules(f"{base}/Backups/Statuses/a.bin") == ["whatsapp_backups"]
    business = "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business"
    assert rules(f"{business}/Databases/msgstore.db.crypt14") == ["whatsapp_databases"]
    assert rules(f"{business}/Backups/a.bin") == ["whatsapp_backups"]


def test_whatsapp_databases_and_backups_in_the_legacy_folders():
    assert rules("/storage/emulated/0/WhatsApp/Databases/msgstore.db.crypt14") == [
        "whatsapp_databases"
    ]
    assert rules("/storage/emulated/0/WhatsApp Business/Backups/a.bin") == ["whatsapp_backups"]


def test_every_volume_counts_and_the_path_is_relative_to_its_root():
    assert rules("/storage/1234-ABCD/WhatsApp/Databases/a.crypt14") == ["whatsapp_databases"]
    # "storage" or the volume's name are not folders of the rule: only what follows the root.
    assert rules("/storage/1234-ABCD/Android/media/com.whatsapp/WhatsApp/Backups/a") == [
        "whatsapp_backups"
    ]


def test_a_path_outside_every_root_matches_nothing():
    assert rules("/elsewhere/WhatsApp/Databases/a.crypt14") == []
    assert rules("/elsewhere/.thumbnails/a.jpg") == []


def test_the_deepest_root_wins_over_one_that_contains_it():
    nested = [Path("/storage"), Path("/storage/emulated/0")]
    path = Path("/storage/emulated/0/WhatsApp/Databases/a.crypt14")
    assert hidden_rules(path, nested) == ["whatsapp_databases"]
    # Relative to /storage the first folder would be "emulated", so a longer root must be used.
    assert hidden_rules(Path("/storage/emulated/0/Pictures/a.jpg"), nested) == []


def test_case_is_ignored():
    assert rules("/storage/emulated/0/whatsapp/DATABASES/a.crypt14") == ["whatsapp_databases"]
    assert rules("/storage/emulated/0/ANDROID/MEDIA/COM.WHATSAPP/WHATSAPP/backups/a") == [
        "whatsapp_backups"
    ]


def test_whole_folder_names_only():
    assert rules("/storage/emulated/0/WhatsApp/Backups2/a") == []
    assert rules("/storage/emulated/0/WhatsApp/MyDatabases/a") == []
    assert rules("/storage/emulated/0/WhatsApp2/Databases/a") == []
    assert rules("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp2/Databases/a") == []


def test_subfolders_are_covered():
    assert rules("/storage/emulated/0/WhatsApp/Databases/old/2020/a.crypt14") == [
        "whatsapp_databases"
    ]


def test_the_folder_must_follow_the_whatsapp_folder_directly():
    assert rules("/storage/emulated/0/Download/WhatsApp/Databases/a") == []
    assert rules("/storage/emulated/0/WhatsApp/Media/Databases/a") == []
    assert rules("/storage/emulated/0/Databases/a") == []


def test_other_android_media_folders_stay_visible():
    assert rules("/storage/emulated/0/Android/media/com.example.app/Databases/a") == []
    assert rules("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/Docs/a.apk") == []
    assert rules("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Voice Notes/a.opus") == []


def test_a_file_in_the_whatsapp_folder_itself_is_not_hidden():
    assert rules("/storage/emulated/0/WhatsApp/Databases") == []  # a file named Databases
    assert rules("/storage/emulated/0/WhatsApp/a.bin") == []


def test_dot_folders_at_any_depth():
    assert rules("/storage/emulated/0/Music/.thumbnails/a.jpg") == ["dot_folders"]
    assert rules("/storage/emulated/0/Pictures/.gs/cache/a.jpg") == ["dot_folders"]
    assert rules("/storage/emulated/0/Pictures/x/.gs/deep/a.jpg") == ["dot_folders"]
    base = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp"
    assert rules(f"{base}/.Shared/a.tmp") == ["dot_folders"]
    assert rules(f"{base}/Media/.Statuses/a.mp4") == ["dot_folders"]
    assert rules("/storage/1234-ABCD/.hidden/a") == ["dot_folders"]


def test_a_dot_file_is_not_a_dot_folder():
    assert rules("/storage/emulated/0/Pictures/.nomedia") == []
    assert rules("/storage/emulated/0/Pictures/.hidden.jpg") == []


def test_a_dot_in_the_middle_or_end_of_a_name_is_not_a_dot_folder():
    assert rules("/storage/emulated/0/Pictures/my.folder/a.jpg") == []
    assert rules("/storage/emulated/0/Pictures/folder./a.jpg") == []


def test_a_dot_in_a_name_above_the_root_does_not_count():
    assert hidden_rules(Path("/mnt/.hidden/sd/Pictures/a.jpg"), [Path("/mnt/.hidden/sd")]) == []


def test_a_file_can_match_two_rules():
    path = "/storage/emulated/0/WhatsApp/Databases/.old/a.crypt14"
    assert rules(path) == ["whatsapp_databases", "dot_folders"]


def test_is_hidden_unless_every_matching_rule_is_shown():
    path = Path("/storage/emulated/0/WhatsApp/Databases/.old/a.crypt14")
    assert is_hidden(path, ROOTS, shown=frozenset())
    assert is_hidden(path, ROOTS, shown={"whatsapp_databases"})
    assert is_hidden(path, ROOTS, shown={"dot_folders"})
    assert not is_hidden(path, ROOTS, shown={"whatsapp_databases", "dot_folders"})
    assert not is_hidden(Path("/storage/emulated/0/Pictures/a.pdf"), ROOTS, shown=frozenset())


def test_an_unknown_shown_rule_changes_nothing():
    path = Path("/storage/emulated/0/Music/.thumbnails/a.jpg")
    assert is_hidden(path, ROOTS, shown={"a_rule_from_a_later_version"})
