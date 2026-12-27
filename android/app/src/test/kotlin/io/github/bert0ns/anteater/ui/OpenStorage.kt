package io.github.bert0ns.anteater.ui

/** "Storage", then one of its tabs, as two taps reach it. */
internal fun ReviewViewModel.openStorage(tab: StorageTab) {
    openStorage()
    storagePage.selectTab(tab)
}
