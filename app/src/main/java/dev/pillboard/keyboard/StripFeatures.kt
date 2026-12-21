package dev.pillboard.keyboard

import android.content.Context

/** Features the top-right strip button can carry (Notes: saved notes, edited in a dock like Translate; Grammar check and Ask AI use the same dock, and show only when AI features are on in Settings). Swipe up/down on the button cycles them; hold shows them all. */
internal enum class StripFeature(val id: String, val label: String, val icon: Int) {
    TRANSLATE("translate", "Translate", R.drawable.ic_translate),
    GRAMMAR("grammar", "Grammar check", R.drawable.ic_grammar),
    ASK_AI("ask_ai", "Ask AI", R.drawable.ic_ai_chat),
    CLIPBOARD("clipboard", "Clipboard", R.drawable.ic_clipboard),
    NOTES("notes", "Notes", R.drawable.ic_notes),
    TEXT_EDIT("text_edit", "Text editing", R.drawable.ic_text_edit),
    CALC("calc", "Calculator", R.drawable.ic_calculator),
    FUN("fun", "Fun mode", R.drawable.ic_fun),
    EMOJI("emoji", "Emoji", R.drawable.ic_emoji),
    REPEAT("repeat", "Repeat last line", R.drawable.ic_redo),
    SETTINGS("settings", "Settings", R.drawable.ic_settings);

    companion object {
        /** Features usable right now (Translate only when it is switched on in Settings). Order = swipe order. */
        fun available(c: Context): List<StripFeature> {
            val all = usable(c)
            val off = hidden(c)
            return all.filter { it.id !in off }.ifEmpty { all }
        }

        /** Ids the person switched off in Settings > Layout > Strip button. */
        fun hidden(c: Context): Set<String> = Prefs.str(c, "strip_off", "").split(",").filter { it.isNotEmpty() }.toSet()

        /** Everything that could be on the button right now, in the person's own order. */
        fun usable(c: Context): List<StripFeature> {
            val order = Prefs.str(c, "strip_order", "").split(",")
            return values().sortedBy { f -> order.indexOf(f.id).let { if (it < 0) order.size + f.ordinal else it } }.filter {
                (it != TRANSLATE || Prefs.bool(c, "translate", false)) &&
                ((it != GRAMMAR && it != ASK_AI) || AiConfig.enabled(c)) &&
                (it != REPEAT || Prefs.bool(c, "repeat_last", false)) &&
                (it != CALC || Prefs.bool(c, "calc", false)) &&
                (it != FUN || FunMode.enabled(c)) &&
                (it != EMOJI || (Prefs.bool(c, "emoji", true) && Prefs.str(c, "emoji_pos", "capsule") == "capsule"))
            }
        }

        fun current(c: Context): StripFeature {
            val l = available(c)
            return l.firstOrNull { it.id == Prefs.str(c, "strip_feature", "") } ?: l.first()
        }
    }
}

/** The icon the button shows now: Fun mode has one for off and one for on, every other feature has a single icon. */
internal fun StripFeature.iconNow(c: Context): Int = if (this == StripFeature.FUN) FunMode.icon(c) else icon
