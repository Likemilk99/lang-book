package app.lectura

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/*
 * Interface language (docs/interface-language.md).
 * English is the default resource set (values/), Russian is values-ru/.
 * The language follows the system unless the user picks one in Settings;
 * the choice is stored by Android itself as the per-app locale (LocaleManager).
 */

/** A string for code without a Compose context (notifications, services, view models). */
fun str(@StringRes id: Int, vararg args: Any): String = LecturaApp.instance.getString(id, *args)

/** A plural for code without a Compose context. The count is also the first format argument. */
fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String =
    LecturaApp.instance.resources.getQuantityString(id, count, *(if (args.isEmpty()) arrayOf<Any>(count) else args))

enum class AppLanguage(val tag: String) {
    SYSTEM(""), RU("ru"), EN("en");

    companion object {
        fun current(context: Context): AppLanguage {
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (locales.isEmpty) return SYSTEM
            return entries.firstOrNull { it != SYSTEM && it.tag == locales[0].language } ?: SYSTEM
        }

        /** Applies at once: Android recreates the activity in the new language. */
        fun set(context: Context, lang: AppLanguage) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                if (lang == SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(lang.tag)
        }
    }
}
