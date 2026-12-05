package app.lectura.model

import androidx.annotation.StringRes
import app.lectura.R
import app.lectura.str

/**
 * Справочник тегов книг. Небольшой и сгруппированный, чтобы фильтр оставался удобным.
 * Тот же список (id) — в pipeline/prepare_book.py (TAGS). Добавлять теги можно, менять id — нет.
 */
object Tags {
    /** [label] is resolved in the current interface language; the id never changes. */
    data class Tag(val id: String, @StringRes val labelRes: Int) {
        val label: String get() = str(labelRes)
    }

    data class Group(@StringRes val titleRes: Int, val tags: List<Tag>) {
        val title: String get() = str(titleRes)
    }

    val groups = listOf(
        Group(
            R.string.tag_group_situations,
            listOf(
                Tag("cafe", R.string.tag_cafe),
                Tag("shopping", R.string.tag_shopping),
                Tag("transport", R.string.tag_transport),
                Tag("travel", R.string.tag_travel),
                Tag("airport", R.string.tag_airport),
                Tag("health", R.string.tag_health),
                Tag("work", R.string.tag_work),
                Tag("study", R.string.tag_study),
                Tag("home", R.string.tag_home),
                Tag("money", R.string.tag_money),
                Tag("officials", R.string.tag_officials),
                Tag("phone", R.string.tag_phone),
            ),
        ),
        Group(
            R.string.tag_group_social,
            listOf(
                Tag("meeting", R.string.tag_meeting),
                Tag("plans", R.string.tag_plans),
                Tag("requests", R.string.tag_requests),
                Tag("opinions", R.string.tag_opinions),
                Tag("family", R.string.tag_family),
                Tag("smalltalk", R.string.tag_smalltalk),
                Tag("problems", R.string.tag_problems),
            ),
        ),
        Group(
            R.string.tag_group_genre,
            listOf(
                Tag("everyday", R.string.tag_everyday),
                Tag("adventure", R.string.tag_adventure),
                Tag("mystery", R.string.tag_mystery),
                Tag("romance", R.string.tag_romance),
                Tag("humor", R.string.tag_humor),
                Tag("classic", R.string.tag_classic),
                Tag("nonfiction", R.string.tag_nonfiction),
            ),
        ),
    )

    private val byId = groups.flatMap { it.tags }.associateBy { it.id }

    fun label(id: String): String = byId[id]?.label ?: id
    fun groupOf(id: String): Group? = groups.firstOrNull { g -> g.tags.any { it.id == id } }

    val levels = listOf("A0", "A1", "A2", "B1", "B2")
}
