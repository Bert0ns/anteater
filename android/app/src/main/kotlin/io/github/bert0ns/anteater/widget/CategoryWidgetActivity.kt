package io.github.bert0ns.anteater.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.categoryName
import io.github.bert0ns.anteater.ui.detectorCategories
import io.github.bert0ns.anteater.ui.title

class CategoryWidgetActivity : WidgetChoiceActivity(CategoryWidgetReceiver::class.java, R.string.widget_category_choice_title) {
    @Composable
    override fun options() = categoryOptions()
}

@Composable
internal fun categoryOptions(): List<Pair<String?, List<WidgetOption>>> {
    val heaviest = WidgetOption(WidgetChoice(), stringResource(R.string.widget_category_heaviest), stringResource(R.string.widget_category_heaviest_hint))
    return listOf(null to listOf(heaviest)) + CleanTab.entries.map { tab ->
        val type = tab.mediaType
        stringResource(tab.title) to tab.detectorCategories.sorted().map {
            WidgetOption(WidgetChoice(type, it), categoryName(it, type), drawing = categoryDrawing(it, type))
        }
    }
}
