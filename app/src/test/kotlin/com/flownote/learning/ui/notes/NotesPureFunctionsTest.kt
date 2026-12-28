package com.flownote.learning.ui.notes

import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.StudySession
import org.junit.Assert.assertEquals
import org.junit.Test

/** 笔记屏纯函数：展示顺序与对照阅读筛选。 */
class NotesPureFunctionsTest {

    private val session = StudySession(
        id = "s", title = "t", course = "c", createdAt = 0L, device = "d",
        notes = listOf(
            NoteItem(id = "a", text = "甲", source = NoteSource.OCR, sourceRef = "", timestamp = 1, confidence = 0.9),
            NoteItem(
                id = "b", text = "translated", source = NoteSource.TRANSLATION, sourceRef = "",
                timestamp = 2, confidence = 0.7, originalText = "原文"
            ),
            NoteItem(
                id = "c", text = "same", source = NoteSource.TRANSLATION, sourceRef = "",
                timestamp = 3, confidence = 0.7, originalText = "same"
            )
        )
    )

    @Test
    fun notesOrdered_isReverseOfInsertionOrder() {
        assertEquals(listOf("c", "b", "a"), notesOrdered(session).map { it.id })
    }

    @Test
    fun notesBilingual_keepsOnlyTranslationWithDistinctOriginal() {
        assertEquals(listOf("b"), notesBilingual(notesOrdered(session)).map { it.id })
    }
}
