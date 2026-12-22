package com.example.ui.screens.memory

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.OperationalState
import com.example.ui.components.CompanionTopHeader
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.HeaderCircleIconButton
import com.example.ui.components.MemoryConstellationHeader
import com.example.ui.components.PastelPillTag
import com.example.ui.components.SectionLabel
import com.example.ui.components.StatusBadge
import com.example.ui.components.categoryAccentPair
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.IvoryBorder
import com.example.ui.theme.VioletAccent
import com.example.ui.theme.VioletAccentSoft

@Composable
fun MemoryScreen(
    onBack: () -> Unit,
    viewModel: MemoryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var selectedCategory by remember { mutableStateOf<MemoryCategory?>(null) }
    var composerExpanded by remember { mutableStateOf(false) }
    var newCategory by remember { mutableStateOf(MemoryCategory.CONTEXT) }
    var newKey by remember { mutableStateOf("") }
    var newValue by remember { mutableStateOf("") }
    var newPinned by remember { mutableStateOf(false) }

    val categoryCounts = remember(state.memoryItems) {
        MemoryCategory.entries.associateWith { cat -> state.memoryItems.count { it.category == cat } }
    }

    val filteredItems = if (selectedCategory == null) {
        state.memoryItems
    } else {
        state.memoryItems.filter { it.category == selectedCategory }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
        ) {
            CompanionTopHeader(
                title = "Persistent Memory",
                subtitle = "Knowledge Map & Encrypted Cache",
                state = state.aiServiceState,
                onBack = onBack,
                trailing = {
                    HeaderCircleIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_status),
                        onClick = viewModel::syncMemory,
                        modifier = Modifier.testTag("memory_sync_button"),
                    )
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Connected Knowledge Map Header (strictly from real entries)
                item {
                    MemoryConstellationHeader(
                        counts = categoryCounts,
                        totalCount = state.memoryItems.size,
                    )
                }

                // Abyss Context Privacy Toggle
                item {
                    GlassSurfaceCard(
                        containerColor = Color.White,
                        shape = RoundedCornerShape(22.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Share Relevant Memories with Abyss",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Stored privately on your phone. Only relevant notes are used when you ask.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.shareWithGemini,
                                onCheckedChange = viewModel::setShareWithGemini,
                                colors = SwitchDefaults.colors(checkedTrackColor = VioletAccent),
                                modifier = Modifier.testTag("memory_share_gemini_switch"),
                            )
                        }
                    }
                }

                state.feedbackMessage?.let { feedback ->
                    item {
                        GlassSurfaceCard(
                            containerColor = VioletAccentSoft,
                            borderColor = VioletAccent.copy(alpha = 0.28f),
                            elevation = 0.dp,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = feedback,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = viewModel::clearFeedback,
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                ) {
                                    Text("OK", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }

                // Category Color Filter Pills
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = selectedCategory == null,
                                onClick = { selectedCategory = null },
                                label = { Text("All (${state.memoryItems.size})") },
                                shape = RoundedCornerShape(50),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BlueAccent,
                                    selectedLabelColor = Color.White,
                                ),
                            )
                        }
                        items(MemoryCategory.entries) { cat ->
                            val (accent, soft) = categoryAccentPair(cat)
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                                label = { Text("${cat.displayName} (${categoryCounts[cat] ?: 0})") },
                                shape = RoundedCornerShape(50),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = accent,
                                    selectedLabelColor = Color.White,
                                    containerColor = soft,
                                    labelColor = accent,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selectedCategory == cat,
                                    borderColor = accent.copy(alpha = 0.2f),
                                ),
                            )
                        }
                    }
                }

                // Collapsible Add Memory Entry Composer
                item {
                    GlassSurfaceCard(
                        containerColor = Color.White,
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        Surface(
                            onClick = { composerExpanded = !composerExpanded },
                            color = Color.Transparent,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(VioletAccentSoft),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = null,
                                            tint = VioletAccent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "Add Memory Entry",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Icon(
                                    imageVector = if (composerExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (composerExpanded) "Collapse composer" else "Expand composer",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = composerExpanded,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically(),
                        ) {
                            Column(modifier = Modifier.padding(top = 12.dp)) {
                                Text(
                                    text = "Category",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(MemoryCategory.entries) { cat ->
                                        val (accent, soft) = categoryAccentPair(cat)
                                        FilterChip(
                                            selected = newCategory == cat,
                                            onClick = { newCategory = cat },
                                            label = { Text(cat.displayName) },
                                            shape = RoundedCornerShape(50),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = accent,
                                                selectedLabelColor = Color.White,
                                                containerColor = soft,
                                                labelColor = accent,
                                            ),
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = newKey,
                                    onValueChange = { newKey = it },
                                    label = { Text("Memory Key (e.g. favorite_coffee)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("memory_key_input"),
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = newValue,
                                    onValueChange = { newValue = it },
                                    label = { Text("Memory Value / Context") },
                                    maxLines = 2,
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("memory_value_input"),
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("Pin to Active Context", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = newPinned,
                                        onCheckedChange = { newPinned = it },
                                        colors = SwitchDefaults.colors(checkedTrackColor = VioletAccent),
                                        modifier = Modifier.testTag("memory_pinned_switch"),
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Button(
                                    onClick = {
                                        if (newKey.isNotBlank() && newValue.isNotBlank()) {
                                            viewModel.addMemory(newCategory, newKey, newValue, newPinned)
                                            newKey = ""
                                            newValue = ""
                                            newPinned = false
                                            composerExpanded = false
                                        }
                                    },
                                    enabled = newKey.isNotBlank() && newValue.isNotBlank(),
                                    shape = RoundedCornerShape(50),
                                    colors = ButtonDefaults.buttonColors(containerColor = VioletAccent),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("memory_save_button"),
                                ) {
                                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Save Memory Entry")
                                }
                            }
                        }
                    }
                }

                item {
                    SectionLabel("Memory Timeline (${filteredItems.size})")
                }

                if (filteredItems.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(VioletAccentSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Psychology,
                                    contentDescription = null,
                                    tint = VioletAccent,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No Memory Entries Yet",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Expand \"Add Memory Entry\" above to store encrypted local facts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(filteredItems, key = { it.id }) { item ->
                        MemoryTimelineRow(
                            item = item,
                            onTogglePin = { viewModel.togglePinned(item.id, item.pinned) },
                            onDelete = { viewModel.deleteMemory(item.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryTimelineRow(
    item: MemoryItem,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    val (accent, soft) = categoryAccentPair(item.category)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        // Timeline rail node
        Column(
            modifier = Modifier
                .width(20.dp)
                .padding(top = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .width(2.dp)
                    .height(68.dp)
                    .background(IvoryBorder),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        GlassSurfaceCard(
            modifier = Modifier.weight(1f),
            borderColor = accent.copy(alpha = 0.22f),
            shape = RoundedCornerShape(22.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                PastelPillTag(
                    text = item.category.displayName.uppercase(),
                    accent = accent,
                    container = soft,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.pinned) {
                        StatusBadge(state = OperationalState.CONNECTED, customLabel = "PINNED")
                    }
                    StatusBadge(state = item.sourceState)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.key,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = item.value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatTimestamp(item.updatedAtMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onTogglePin,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.3f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            if (item.pinned) "Unpin" else "Pin",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                        )
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text("Delete", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
