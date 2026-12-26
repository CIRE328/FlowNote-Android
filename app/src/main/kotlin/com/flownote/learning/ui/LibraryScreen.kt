@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.flownote.learning.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flownote.learning.R
import com.flownote.learning.model.t

@Composable
fun LibraryScreen() {
    val c = flowColors()
    val haptics = rememberFlowHaptics()
    val motion = MaterialTheme.motionScheme
    var libTab by remember { mutableStateOf(0) }

    Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = screenTopPadding(), bottom = screenBottomPadding())
        ) {
            FlowSegmented(
                options = listOf(t(R.string.apppanels_material_organizing) to "0", t(R.string.apppanels_goals_plans) to "1"),
                selected = libTab.toString(),
                onSelect = {
                    val next = it.toIntOrNull() ?: 0
                    if (next != libTab) haptics.tick()
                    libTab = next
                },
                modifier = Modifier.fillMaxWidth()
            )
            Box(modifier = Modifier.height(12.dp))
            AnimatedContent(
                targetState = libTab,
                transitionSpec = {
                    (fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                        scaleIn(animationSpec = motion.defaultSpatialSpec<Float>(), initialScale = 0.96f))
                        .togetherWith(
                            fadeOut(animationSpec = motion.fastEffectsSpec<Float>()) +
                                scaleOut(animationSpec = motion.fastSpatialSpec<Float>(), targetScale = 0.98f)
                        )
                },
                label = "libraryTab"
            ) { tab ->
                if (tab == 0) MaterialPanelContent() else GoalPanelContent()
            }
        }
    }
}
