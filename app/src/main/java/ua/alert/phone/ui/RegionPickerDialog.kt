package ua.alert.phone.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.alert.phone.R
import ua.alert.phone.i18n.localizedRegionTypeLabel
import ua.alert.phone.network.RegionsSourceState
import ua.alert.phone.ui.theme.rememberSettingsSemanticColors
import ua.alert.shared.RegionNode
import ua.alert.shared.SelectedRegionConfig

private data class IndexedRegionEntry(
    val path: List<RegionNode>,
    val node: RegionNode,
    val hasChildren: Boolean,
    val searchNameLower: String,
    val subtitle: String
)

private data class RegionSearchIndex(
    val entries: List<IndexedRegionEntry> = emptyList(),
    val pathById: Map<String, List<RegionNode>> = emptyMap()
)

private val SelectedRowShape = RoundedCornerShape(24.dp)
private val SegmentedShapeSingle = RoundedCornerShape(20.dp)
private val SegmentedShapeTop = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
private val SegmentedShapeMiddle = RoundedCornerShape(4.dp)
private val SegmentedShapeBottom = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 20.dp, bottomEnd = 20.dp)

private fun buildRegionSearchIndex(
    context: android.content.Context,
    roots: List<RegionNode>
): RegionSearchIndex {
    if (roots.isEmpty()) return RegionSearchIndex()
    val entries = ArrayList<IndexedRegionEntry>(1600)
    val pathById = HashMap<String, List<RegionNode>>(1600)
    fun dfs(nodes: List<RegionNode>, parentPath: List<RegionNode>, parentText: String) {
        for (node in nodes) {
            val path = parentPath + node
            val hasChildren = node.regionChildIds.isNotEmpty()
            val typeLabel = localizedRegionTypeLabel(context, node.regionType)
            val subtitle = if (parentText.isNotEmpty()) "$typeLabel • $parentText" else typeLabel
            entries.add(
                IndexedRegionEntry(
                    path = path,
                    node = node,
                    hasChildren = hasChildren,
                    searchNameLower = node.regionName.lowercase(),
                    subtitle = subtitle
                )
            )
            pathById[node.regionId] = path
            if (hasChildren) {
                val nextParentText = if (parentText.isNotEmpty()) {
                    "$parentText • ${node.regionName}"
                } else {
                    node.regionName
                }
                dfs(node.regionChildIds, path, nextParentText)
            }
        }
    }
    dfs(roots, emptyList(), "")
    return RegionSearchIndex(entries = entries, pathById = pathById)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RegionPickerDialog(
    currentRegion: SelectedRegionConfig,
    regionsTree: List<RegionNode>,
    regionsSource: RegionsSourceState,
    onRetryLoadRegions: () -> Unit,
    onClearRegion: () -> Unit,
    onDismiss: () -> Unit,
    onRegionSelected: (SelectedRegionConfig) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val semanticColors = rememberSettingsSemanticColors()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val regionIndex by produceState(
        initialValue = RegionSearchIndex(),
        key1 = regionsTree,
        key2 = context
    ) {
        value = withContext(Dispatchers.Default) {
            buildRegionSearchIndex(context, regionsTree)
        }
    }

    var browsingPath by remember { mutableStateOf<List<RegionNode>>(emptyList()) }
    var pendingSelectionPath by remember { mutableStateOf<List<RegionNode>?>(null) }
    var hasUserModifiedSelection by remember { mutableStateOf(false) }
    LaunchedEffect(regionIndex, currentRegion.activeRegionId) {
        if (!hasUserModifiedSelection) {
            pendingSelectionPath = regionIndex.pathById[currentRegion.activeRegionId]
        }
    }
    var searchQuery by remember { mutableStateOf("") }

    val trimmedQuery = searchQuery.trim()
    val isSearching = trimmedQuery.isNotEmpty()

    val currentLevelList: List<RegionNode> = remember(browsingPath, regionsTree) {
        browsingPath.lastOrNull()?.regionChildIds ?: regionsTree
    }

    val searchMatches by produceState(
        initialValue = emptyList<IndexedRegionEntry>(),
        key1 = regionIndex,
        key2 = trimmedQuery
    ) {
        value = if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                val queryLower = trimmedQuery.lowercase()
                val results = ArrayList<IndexedRegionEntry>(100)
                for (entry in regionIndex.entries) {
                    if (entry.searchNameLower.contains(queryLower)) {
                        results.add(entry)
                        if (results.size >= 100) break
                    }
                }
                results
            }
        }
    }

    val pendingActiveId = pendingSelectionPath?.lastOrNull()?.regionId

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
        ) {
            // Sheet Header (Back arrow + Title) — matches Figma 06/07
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        when {
                            isSearching -> searchQuery = ""
                            browsingPath.isNotEmpty() -> browsingPath = browsingPath.dropLast(1)
                            else -> onDismiss()
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.region_sheet_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (!regionsSource.isLiveFromApi && !regionsSource.isLoading) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = regionsSource.errorMessage
                                ?: stringResource(R.string.region_fallback_warning),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRetryLoadRegions) {
                            Text(stringResource(R.string.action_refresh))
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Rounded Search Bar (Figma 06/07)
            val parentName = browsingPath.lastOrNull()?.regionName
            val placeholder = if (parentName != null) {
                stringResource(R.string.region_search_nested, parentName)
            } else {
                stringResource(R.string.region_search_root)
            }

            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.action_clear)
                            )
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    }
                ),
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            )

            // Current Region Card on root (Figma 06)
            if (!isSearching && browsingPath.isEmpty() && !currentRegion.isEmpty) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentRegion.activeRegionName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.region_currently_selected),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                        IconButton(onClick = onClearRegion) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.action_remove_region)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Main Segmented Region List
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    regionsSource.isLoading && currentLevelList.isEmpty() -> {
                        LoadingIndicator(modifier = Modifier.align(Alignment.Center))
                    }
                    isSearching && searchMatches.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.region_empty_search),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    !isSearching && currentLevelList.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.region_empty_list),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    isSearching -> {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            itemsIndexed(
                                searchMatches,
                                key = { idx, match -> "${idx}_${match.node.regionId}" }
                            ) { index, match ->
                                val node = match.node
                                val hasChildren = match.hasChildren
                                val isSelected = pendingActiveId == node.regionId
                                val shape = if (isSelected) {
                                    SelectedRowShape
                                } else {
                                    segmentedRowShape(index, searchMatches.size)
                                }

                                RegionRowItem(
                                    title = node.regionName,
                                    subtitle = match.subtitle,
                                    isSelected = isSelected,
                                    hasChildren = hasChildren,
                                    checkColor = semanticColors.statusGreen,
                                    shape = shape,
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        if (hasChildren) {
                                            browsingPath = match.path
                                            searchQuery = ""
                                        } else {
                                            hasUserModifiedSelection = true
                                            pendingSelectionPath = match.path
                                        }
                                    },
                                    onQuickSelect = if (hasChildren) {
                                        {
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                            hasUserModifiedSelection = true
                                            pendingSelectionPath = match.path
                                        }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                    }
                    else -> {
                        AnimatedContent(
                            targetState = browsingPath,
                            label = "region_step"
                        ) { stepPath ->
                            val parentNode = stepPath.lastOrNull()
                            val nodes = parentNode?.regionChildIds ?: regionsTree
                            val showAllOfParent = parentNode != null
                            val totalItems = nodes.size + if (showAllOfParent) 1 else 0

                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                contentPadding = PaddingValues(bottom = 12.dp)
                            ) {
                                if (parentNode != null) {
                                    val isParentSelected = pendingActiveId == parentNode.regionId
                                    val shape = if (isParentSelected) {
                                        SelectedRowShape
                                    } else {
                                        segmentedRowShape(0, totalItems)
                                    }
                                    item(key = "all_of_${parentNode.regionId}") {
                                        RegionRowItem(
                                            title = stringResource(R.string.region_all_of, parentNode.regionName),
                                            subtitle = null,
                                            isSelected = isParentSelected,
                                            hasChildren = false,
                                            checkColor = semanticColors.statusGreen,
                                            shape = shape,
                                            onClick = {
                                                hasUserModifiedSelection = true
                                                pendingSelectionPath = stepPath
                                            }
                                        )
                                    }
                                }

                                itemsIndexed(nodes, key = { idx, item -> "${idx}_${item.regionId}" }) { idx, node ->
                                    val visualIndex = idx + if (showAllOfParent) 1 else 0
                                    val hasChildren = node.regionChildIds.isNotEmpty()
                                    val isSelected = pendingActiveId == node.regionId
                                    val shape = if (isSelected) {
                                        SelectedRowShape
                                    } else {
                                        segmentedRowShape(visualIndex, totalItems)
                                    }

                                    RegionRowItem(
                                        title = node.regionName,
                                        subtitle = null,
                                        isSelected = isSelected,
                                        hasChildren = hasChildren,
                                        checkColor = semanticColors.statusGreen,
                                        shape = shape,
                                        onClick = {
                                            val nextPath = stepPath + node
                                            if (hasChildren) {
                                                browsingPath = nextPath
                                            } else {
                                                hasUserModifiedSelection = true
                                                pendingSelectionPath = nextPath
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Confirm pill button (Figma 07 — shown when a selection is pending/changed)
            val pending = pendingSelectionPath
            if (pending != null && (browsingPath.isNotEmpty() || pending.lastOrNull()?.regionId != currentRegion.activeRegionId)) {
                Button(
                    onClick = { onRegionSelected(SelectedRegionConfig.fromPath(pending)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 16.dp)
                        .height(56.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text(
                        text = stringResource(R.string.action_confirm),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun RegionRowItem(
    title: String,
    subtitle: String?,
    isSelected: Boolean,
    hasChildren: Boolean,
    checkColor: Color,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    onQuickSelect: (() -> Unit)? = null
) {
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (isSelected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.LocationOn,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(12.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (hasChildren && onQuickSelect != null) {
                TextButton(
                    onClick = onQuickSelect,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(
                        text = stringResource(R.string.action_select),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            if (isSelected) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color.Transparent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = checkColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else if (hasChildren) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private fun segmentedRowShape(index: Int, totalCount: Int): RoundedCornerShape {
    return when {
        totalCount <= 1 -> SegmentedShapeSingle
        index == 0 -> SegmentedShapeTop
        index == totalCount - 1 -> SegmentedShapeBottom
        else -> SegmentedShapeMiddle
    }
}
