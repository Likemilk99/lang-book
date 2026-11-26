package app.lectura.review

import app.lectura.data.SavedWord

/**
 * Один подход повторения — не больше [SIZE] слов и фраз вместе, чтобы его можно было закончить.
 * Сначала те, что уже учили и дольше всего ждут (их легче всего забыть), но не меньше [MIN_NEW]
 * новых, чтобы новые слова тоже двигались; новые — в порядке добавления.
 * Words and phrases together: phrases take at most [MAX_PHRASES] of the batch while words are waiting
 * (many lines saved from «Живой разговор» must not crowd the words out); with fewer words they fill the rest.
 */
object SessionBatch {
    const val SIZE = 20
    const val MIN_NEW = 5
    /** 40 % of a full batch. */
    const val MAX_PHRASES = 8

    fun isNew(w: SavedWord) = w.reps == 0 && w.stage == 0

    fun pick(due: List<SavedWord>, size: Int = SIZE): List<SavedWord> {
        val (phrases, words) = due.partition { it.isPhrase }
        if (phrases.isEmpty() || words.isEmpty()) return pickPlain(due, size)
        val cap = size * MAX_PHRASES / SIZE
        val nPhrases = minOf(phrases.size, maxOf(cap, size - words.size))
        val nWords = minOf(words.size, size - nPhrases)
        // The «at least MIN_NEW new» floor is shared, not doubled: words get their part of it, phrases the rest.
        val wordsNew = (MIN_NEW * nWords + size - 1) / size
        return (pickPlain(words, nWords, wordsNew) + pickPlain(phrases, nPhrases, MIN_NEW - wordsNew)).shuffled()
    }

    private fun pickPlain(due: List<SavedWord>, size: Int, minNew: Int = MIN_NEW): List<SavedWord> {
        val (fresh, old) = due.partition(::isNew)
        val reviewed = old.sortedBy { it.due }
        val newest = fresh.sortedBy { it.createdAt }
        var nNew = minOf(newest.size, size, maxOf(minNew, size - reviewed.size))
        val nOld = minOf(reviewed.size, size - nNew)
        nNew = minOf(newest.size, size - nOld)
        return (reviewed.take(nOld) + newest.take(nNew)).shuffled()
    }
}
