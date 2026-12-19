package com.rebyb.vokey.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rebyb.vokey.ai.BuiltInToolInfo
import com.rebyb.vokey.ui.theme.VokeyBackground
import com.rebyb.vokey.ui.theme.VokeyBorder
import com.rebyb.vokey.ui.theme.VokeyDanger
import com.rebyb.vokey.ui.theme.VokeyPrimary
import com.rebyb.vokey.ui.theme.VokeySecondary
import com.rebyb.vokey.ui.theme.VokeySuccess
import com.rebyb.vokey.ui.theme.VokeySurface
import com.rebyb.vokey.ui.theme.VokeySurfaceElevated
import com.rebyb.vokey.ui.theme.VokeyTextPrimary
import com.rebyb.vokey.ui.theme.VokeyTextSecondary
import com.rebyb.vokey.ui.theme.VokeyWarning

/**
 * Displays all built-in on-device AI tools, their live readiness/permission state,
 * parameters, and Screen-OFF capability inside the app.
 */
@Composable
fun BuiltInToolsScreen(
    tools: List<BuiltInToolInfo>,
    onBack: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }

    val categories = remember(tools) {
        listOf("All") + tools.map { it.category }.distinct()
    }
    val readyCount = remember(tools) { tools.count { it.isReady } }
    val filteredTools = remember(tools, searchQuery, selectedCategory) {
        val q = searchQuery.trim().lowercase()
        tools.filter { tool ->
            val catMatch = selectedCategory == "All" || tool.category == selectedCategory
            val textMatch = q.isEmpty() ||
                tool.name.lowercase().contains(q) ||
                tool.description.lowercase().contains(q) ||
                tool.category.lowercase().contains(q)
            catMatch && textMatch
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VokeyBackground)
            .systemBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = VokeyTextPrimary
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column {
                Text(
                    text = "Built-in Tools (${tools.size})",
                    color = VokeyTextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$readyCount/${tools.size} tools active & ready (no MacroDroid needed)",
                    color = VokeySuccess,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = { Text("Search tools (e.g. weather, notes, flash)") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = VokeyTextPrimary,
                unfocusedTextColor = VokeyTextPrimary,
                focusedBorderColor = VokeyPrimary,
                unfocusedBorderColor = VokeyBorder,
                focusedLabelColor = VokeyPrimary,
                unfocusedLabelColor = VokeyTextSecondary,
                cursorColor = VokeyPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            categories.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = VokeyPrimary.copy(alpha = 0.2f),
                        selectedLabelColor = VokeyPrimary,
                        containerColor = VokeySurface,
                        labelColor = VokeyTextSecondary
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            filteredTools.forEach { tool ->
                val (statusLabel, statusColor) = when {
                    !tool.isEnabled -> "Disabled" to VokeyTextSecondary
                    tool.isReady -> "Ready" to VokeySuccess
                    else -> "Permission Needed" to VokeyWarning
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = VokeySurface),
                    border = BorderStroke(1.dp, VokeyBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tool.name,
                                color = VokeyPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = statusColor.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = statusLabel,
                                    color = statusColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        Text(
                            text = tool.description,
                            color = VokeyTextPrimary,
                            fontSize = 12.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = VokeySurfaceElevated
                            ) {
                                Text(
                                    text = tool.category,
                                    color = VokeySecondary,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (tool.worksScreenOff) {
                                    VokeySuccess.copy(alpha = 0.12f)
                                } else {
                                    VokeyWarning.copy(alpha = 0.12f)
                                }
                            ) {
                                Text(
                                    text = tool.screenOffNote,
                                    color = if (tool.worksScreenOff) VokeySuccess else VokeyWarning,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }

                        Text(
                            text = "Params: ${tool.paramsSummary}",
                            color = VokeyTextSecondary,
                            fontSize = 11.sp
                        )

                        if (!tool.missingRequirement.isNullOrBlank()) {
                            Text(
                                text = "Action needed: ${tool.missingRequirement}",
                                color = VokeyDanger,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
