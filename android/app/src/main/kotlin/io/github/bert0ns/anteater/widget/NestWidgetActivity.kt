package io.github.bert0ns.anteater.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.title

class NestWidgetActivity : WidgetChoiceActivity(NestWidgetReceiver::class.java, R.string.widget_nest_name) {
    @Composable
    override fun options(): List<Pair<String?, List<WidgetOption>>> {
        val heaviest = WidgetOption(WidgetChoice(), stringResource(R.string.widget_nest_heaviest))
        val types = CleanTab.entries.map { WidgetOption(WidgetChoice(it.mediaType), stringResource(it.title)) }
        return listOf(null to (listOf(heaviest) + types))
    }
}
