package io.github.bert0ns.anteater.widget

import androidx.compose.runtime.Composable
import io.github.bert0ns.anteater.R

class NestWidgetActivity : WidgetChoiceActivity(NestWidgetReceiver::class.java, R.string.widget_nest_name) {
    @Composable
    override fun options() = typeOptions()
}
