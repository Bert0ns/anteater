import importlib.util
from pathlib import Path

import numpy as np

_SCRIPT = Path(__file__).parents[1] / "scripts" / "study_text_search.py"
_spec = importlib.util.spec_from_file_location("study_text_search", _SCRIPT)
study = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(study)

SCORES = np.array([[0.9, 0.8, 0.1, 0.0], [0.5, 0.4, 0.3, 0.2]])
RELEVANT = np.array([[True, True, False, False], [False, False, True, False]])


def test_a_query_takes_the_photos_with_either_label_or_with_both():
    photos = {"Dog": {"a", "b"}, "Snow": {"b", "c"}}

    assert study.matching("Dog", photos) == {"a", "b"}
    assert study.matching("Dog|Snow", photos) == {"a", "b", "c"}
    assert study.matching("Dog+Snow", photos) == {"b"}


def test_precision_counts_the_relevant_photos_among_the_best():
    assert study.precision(SCORES, RELEVANT, top=2).tolist() == [1.0, 0.0]


def test_a_thinned_library_keeps_only_some_matches_of_each_query():
    scores = np.array([[0.9, 0.8, 0.7] + [0.5] * 20])
    relevant = np.array([[True] * 3 + [False] * 20])

    assert study.thinned(scores, relevant, keep=3) == 3
    assert study.thinned(scores, relevant, keep=1) == 1


def test_the_best_cut_is_the_one_with_the_best_mean_f1():
    cut, one, own = study.best_cuts(SCORES, RELEVANT)

    # At 0.3 the first query is exact, and the second shows three photos for its one.
    assert 0.2 < cut <= 0.3
    assert one == (1.0 + 0.5) / 2
    assert own == one  # the second query's photo is behind two others at any cut


def test_a_query_is_translated_by_its_longest_known_words():
    table = {"cane": "dog", "neve": "snow", "carta": "paper", "carta d'identità": "identity card"}

    assert study.translate("Carta d'identità", table) == "identity card"
    assert study.translate("cane nella neve", table) == "dog nella snow"
