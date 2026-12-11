package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.CustomAllocationGroup
import com.example.domain.model.SupportedCurrency
import com.example.domain.model.ValuedHolding
import com.example.ui.theme.LocalWealthColors
import com.example.ui.theme.NumericTextStyles
import com.example.util.CurrencyFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ManageAllocationGroupsSheet(
    groups: List<CustomAllocationGroup>,
    valuedHoldings: List<ValuedHolding>,
    displayCurrency: SupportedCurrency,
    isBalanceHidden: Boolean,
    onCreateGroup: (name: String, colorIndex: Int) -> Unit,
    onUpdateGroup: (groupId: String, name: String, colorIndex: Int) -> Unit,
    onDeleteGroup: (groupId: String) -> Unit,
    onToggleHoldingInGroup: (groupId: String, holdingId: Long) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val wealthColors = LocalWealthColors.current
    val scrollState = rememberScrollState()

    var newGroupName by remember { mutableStateOf("") }
    var newGroupColorIndex by remember { mutableIntStateOf(groups.size % wealthColors.customGroupColors.size) }
    var expandedGroupId by remember { mutableStateOf(groups.firstOrNull()?.id) }
    var editingGroupId by remember { mutableStateOf<String?>(null) }
    var editName by remember { mutableStateOf("") }
    var editColorIndex by remember { mutableIntStateOf(0) }
    var groupToDelete by remember { mutableStateOf<CustomAllocationGroup?>(null) }
    var previousGroupIds by remember { mutableStateOf(groups.map { it.id }.toSet()) }

    LaunchedEffect(groups) {
        val currentIds = groups.map { it.id }.toSet()
        val newlyAdded = groups.firstOrNull { it.id !in previousGroupIds }
        if (newlyAdded != null) {
            expandedGroupId = newlyAdded.id
        } else if (expandedGroupId != null && expandedGroupId !in currentIds) {
            expandedGroupId = groups.firstOrNull()?.id
        }
        previousGroupIds = currentIds
    }

    val sortedHoldings = remember(valuedHoldings) {
        valuedHoldings.sortedByDescending { it.totalValueDisplay }
    }
    val holdingGroupNameMap = remember(groups) {
        buildMap<Long, String> {
            groups.forEach { group ->
                group.holdingIds.forEach { holdingId ->
                    if (!containsKey(holdingId)) {
                        put(holdingId, group.name)
                    }
                }
            }
        }
    }
    val holdingsById = remember(valuedHoldings) {
        valuedHoldings.associateBy { it.holding.id }
    }

    BackHandler(onBack = onDismiss)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Custom Allocation Groups",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Group assets for your custom pie chart. Unassigned holdings stay hidden in Custom Groups mode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close manage groups")
                }
            }

            // Create New Group Card
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "CREATE GROUP",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        placeholder = { Text("e.g., Core Growth, Safe Haven, Cash Buffer") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_custom_group_name_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            wealthColors.customGroupColors.forEachIndexed { idx, swatchColor ->
                                GroupColorSwatch(
                                    color = swatchColor,
                                    selected = newGroupColorIndex == idx,
                                    onClick = { newGroupColorIndex = idx },
                                    testTag = "new_group_color_$idx"
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Button(
                            onClick = {
                                val trimmed = newGroupName.trim()
                                if (trimmed.isNotEmpty()) {
                                    onCreateGroup(trimmed, newGroupColorIndex)
                                    newGroupName = ""
                                    newGroupColorIndex = (newGroupColorIndex + 1) % wealthColors.customGroupColors.size
                                }
                            },
                            enabled = newGroupName.trim().isNotEmpty(),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("create_custom_group_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add")
                        }
                    }
                }
            }

            if (groups.isEmpty()) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "No custom groups yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Create your first group above, then select which holdings belong inside it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                groups.forEach { group ->
                    val isExpanded = expandedGroupId == group.id
                    val isEditing = editingGroupId == group.id
                    val groupColor = wealthColors.customGroupColor(group.colorIndex)
                    val assignedValue = group.holdingIds.distinct().sumOf { id ->
                        holdingsById[id]?.totalValueDisplay ?: 0.0
                    }
                    val activeAssignedCount = group.holdingIds.distinct().count { it in holdingsById }

                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = if (isExpanded) 1.5.dp else 1.dp,
                            color = if (isExpanded) groupColor.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_group_card_${group.id}")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        expandedGroupId = if (isExpanded) null else group.id
                                    }
                                    .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(groupColor)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val countLabel = if (activeAssignedCount == 1) "1 holding" else "$activeAssignedCount holdings"
                                    val valText = CurrencyFormatter.formatCompact(
                                        amount = assignedValue,
                                        currencyCode = displayCurrency.code,
                                        isHidden = isBalanceHidden
                                    )
                                    Text(
                                        text = "$countLabel · $valText",
                                        style = NumericTextStyles.subAmount,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (isEditing) {
                                            editingGroupId = null
                                        } else {
                                            editingGroupId = group.id
                                            editName = group.name
                                            editColorIndex = group.colorIndex
                                            expandedGroupId = group.id
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("edit_custom_group_${group.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Edit,
                                        contentDescription = "Edit ${group.name}",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (activeAssignedCount == 0) {
                                            onDeleteGroup(group.id)
                                        } else {
                                            groupToDelete = group
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("delete_custom_group_${group.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = "Delete ${group.name}",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Icon(
                                    imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                            }

                            AnimatedVisibility(visible = isEditing) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = editName,
                                        onValueChange = { editName = it },
                                        label = { Text("Group Name") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        wealthColors.customGroupColors.forEachIndexed { idx, swatchColor ->
                                            GroupColorSwatch(
                                                color = swatchColor,
                                                selected = editColorIndex == idx,
                                                onClick = { editColorIndex = idx }
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        TextButton(onClick = { editingGroupId = null }) {
                                            Text("Cancel")
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Button(
                                            onClick = {
                                                val trimmed = editName.trim()
                                                if (trimmed.isNotEmpty()) {
                                                    onUpdateGroup(group.id, trimmed, editColorIndex)
                                                    editingGroupId = null
                                                }
                                            },
                                            enabled = editName.trim().isNotEmpty()
                                        ) {
                                            Text("Save")
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(visible = isExpanded) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    if (sortedHoldings.isEmpty()) {
                                        Text(
                                            text = "No holdings in portfolio yet.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(14.dp)
                                        )
                                    } else {
                                        Text(
                                            text = "Tap assets to assign to ${group.name}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp)
                                        )
                                        sortedHoldings.forEachIndexed { idx, item ->
                                            val holdingId = item.holding.id
                                            val isAssignedHere = holdingId in group.holdingIds
                                            val otherGroup = holdingGroupNameMap[holdingId]?.takeIf { !isAssignedHere }

                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .minimumInteractiveComponentSize()
                                                    .clickable {
                                                        onToggleHoldingInGroup(group.id, holdingId)
                                                    }
                                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                                    .testTag("group_assign_${group.id}_${item.holding.symbol}"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = if (isAssignedHere) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                                                    contentDescription = if (isAssignedHere) "Assigned to ${group.name}" else "Not in ${group.name}",
                                                    tint = if (isAssignedHere) groupColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = item.holding.symbol,
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        if (otherGroup != null) {
                                                            Text(
                                                                text = "In: $otherGroup",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier
                                                                    .background(
                                                                        MaterialTheme.colorScheme.surfaceVariant,
                                                                        RoundedCornerShape(6.dp)
                                                                    )
                                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        text = item.holding.name,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = CurrencyFormatter.formatCompact(
                                                        amount = item.totalValueDisplay,
                                                        currencyCode = displayCurrency.code,
                                                        isHidden = isBalanceHidden
                                                    ),
                                                    style = NumericTextStyles.subAmount,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            if (idx < sortedHoldings.lastIndex) {
                                                HorizontalDivider(
                                                    modifier = Modifier.padding(horizontal = 14.dp),
                                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
            ) {
                Text("Done")
            }
        }
    }

    val pendingDelete = groupToDelete
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { groupToDelete = null },
            title = { Text("Delete \"${pendingDelete.name}\"?") },
            text = { Text("Holdings in this group will become unassigned and hidden in the Custom Groups chart.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteGroup(pendingDelete.id)
                        groupToDelete = null
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { groupToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun GroupColorSwatch(
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String? = null
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .let { mod -> if (testTag != null) mod.testTag(testTag) else mod },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(color)
                .then(
                    if (selected) {
                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "Selected color",
                    tint = if (color.luminance() > 0.45f) Color(0xFF141816) else Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}
