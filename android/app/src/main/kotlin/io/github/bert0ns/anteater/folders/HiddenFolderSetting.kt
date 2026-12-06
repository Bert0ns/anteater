package io.github.bert0ns.anteater.folders

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * The preset rules that hide a file (docs/design.md §4) the user turned off, so their files show. Only those are stored, so a rule
 * added in a later version starts hidden. A stored id that is no rule any more is ignored.
 */
class HiddenFolderSetting(private val preferences: SharedPreferences) {
    /** The ids of the rules the user turned off. Pass them to [isHidden]. */
    val shown: Set<String>
        get() = preferences.getStringSet(KEY, emptySet()).orEmpty().filterTo(mutableSetOf()) { it in HIDDEN_RULES }

    fun isShown(rule: String): Boolean = rule in shown

    /** [shown] true turns [rule] off, so its files show; false turns it back on. */
    fun setShown(rule: String, shown: Boolean) {
        require(rule in HIDDEN_RULES) { "not a hidden folder rule: $rule" }
        val next = if (shown) this.shown + rule else this.shown - rule
        preferences.edit { if (next.isEmpty()) remove(KEY) else putStringSet(KEY, next) }
    }

    private companion object {
        const val KEY = "shown_hidden_rules"
    }
}
