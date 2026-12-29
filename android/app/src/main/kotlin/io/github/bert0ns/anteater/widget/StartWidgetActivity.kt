package io.github.bert0ns.anteater.widget

import androidx.compose.runtime.Composable
import io.github.bert0ns.anteater.R

/** The page where the user picks the type of a [StartWidget], when it is added and later (docs/design.md §8). */
class StartWidgetActivity : WidgetChoiceActivity(StartWidgetReceiver::class.java, R.string.widget_start_name) {
    @Composable
    override fun options() = typeOptions()
}
