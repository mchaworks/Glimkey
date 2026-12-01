package dev.pillboard.keyboard

/** What changed, newest first. The top entry is what the one-time "What's new" sheet shows after an update. */
object Changelog {
    class Entry(val title: String, val notes: List<String>)

    val entries = listOf(
        Entry("Glimkey v1", listOf(
            "First stable release: version 1.0",
            "Suggestions now cover 12 languages: English, Indonesian, Spanish, French, German, Portuguese, Italian, Dutch, Turkish, Polish, Swedish and Malay",
            "The language is detected from what you type, and mixed-language messages work",
            "Any other language is learned as you write, on your device",
        )),
        Entry("Updates, fixes and polish", listOf(
            "Update page in the ⋯ menu: check, download and install new builds without leaving the app",
            "Changelog: this sheet, shown once after an update, and under About",
            "Settings now run full screen, under the status bar",
            "Compact ⋯ menu that no longer covers the header",
            "Tap effects appear under your finger on 123 and ABC",
            "Caps lock now ends when you return to ABC from 123",
            "Fixed signing key: new builds install over the old one, no more conflicts",
        )),
    )

    fun text(all: Boolean): List<Entry> = if (all) entries else entries.take(1)
}
