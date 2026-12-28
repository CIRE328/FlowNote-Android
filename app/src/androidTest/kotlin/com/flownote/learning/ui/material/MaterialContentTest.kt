package com.flownote.learning.ui.material

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flownote.learning.R
import com.flownote.learning.model.MaterialItem
import com.flownote.learning.model.MaterialLang
import com.flownote.learning.model.MaterialOrigin
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.t
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 资料库屏 Content 无状态渲染：空态引导与列表条目。 */
@RunWith(AndroidJUnit4::class)
class MaterialContentTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun emptyLibrary_showsEmptyHint() {
        rule.setContent {
            MaterialTheme {
                MaterialContent(
                    state = MaterialUiState(),
                    draft = MaterialDraftState(),
                    onAction = {},
                    onPickImportFile = {},
                    onOpenFile = {}
                )
            }
        }
        rule.onNodeWithText(t(R.string.material_library), substring = true).assertExists()
        rule.onNodeWithText(t(R.string.material_the_library_is_empty_add_or_import)).assertExists()
    }

    @Test
    fun singleItem_showsItemTitle() {
        rule.setContent {
            MaterialTheme {
                MaterialContent(
                    state = MaterialUiState(
                        items = listOf(
                            MaterialItem(
                                id = "mat-test-1",
                                title = "第 3 讲 · 约束与布局",
                                content = "父节点给出的约束决定子节点能取多大。",
                                course = "Android 开发",
                                scene = StudyScene.IN_CLASS,
                                lang = MaterialLang.ZH,
                                origin = MaterialOrigin.PASTE,
                                createdAt = 1_767_000_000_000L
                            )
                        )
                    ),
                    draft = MaterialDraftState(),
                    onAction = {},
                    onPickImportFile = {},
                    onOpenFile = {}
                )
            }
        }
        rule.onNodeWithText("第 3 讲 · 约束与布局").assertExists()
    }
}
