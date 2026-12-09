package ua.alert.phone.ui

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ua.alert.phone.network.RegionsSourceState
import ua.alert.shared.RegionNode
import ua.alert.shared.SelectedRegionConfig
import ua.alert.shared.regionTypeUkrainianLabel

private data class SearchRegionMatch(
    val path: List<RegionNode>
) {
    val node: RegionNode get() = path.last()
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var browsingPath by remember(regionsTree) {
        val found = findPathInTree(regionsTree, currentRegion.activeRegionId)
        val initial = when {
            found.isEmpty() -> emptyList()
            found.last().regionChildIds.isNotEmpty() -> found
            else -> found.dropLast(1)
        }
        mutableStateOf(initial)
    }
    var searchQuery by remember { mutableStateOf("") }

    val trimmedQuery = searchQuery.trim()
    val isSearching = trimmedQuery.isNotEmpty()

    val currentLevelList: List<RegionNode> = remember(browsingPath, regionsTree) {
        browsingPath.lastOrNull()?.regionChildIds ?: regionsTree
    }

    val searchMatches: List<SearchRegionMatch> = remember(regionsTree, trimmedQuery) {
        if (trimmedQuery.isEmpty()) emptyList() else flattenMatches(regionsTree, trimmedQuery)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 20.dp)
        ) {
            // Sheet Title
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Регіон оповіщення",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = browsingPath.takeIf { it.isNotEmpty() }
                            ?.joinToString(" • ") { it.regionName }
                            ?: currentRegion.fullBreadcrumb.ifBlank { "Оберіть область, район або громаду" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Закрити")
                }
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
                                ?: "Завантажено скорочений список областей. Для вибору районів і громад налаштуйте UKRAINE_ALARM_API_TOKEN на сервері.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onRetryLoadRegions) {
                            Text("Оновити")
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Interactive Breadcrumb Bar across all hierarchy levels
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "root_ukraine") {
                    val isRootSelected = browsingPath.isEmpty() && !isSearching
                    Surface(
                        shape = RoundedCornerShape(100.dp),
                        color = if (isRootSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .clickable {
                                browsingPath = emptyList()
                                searchQuery = ""
                            }
                    ) {
                        Text(
                            text = "Україна",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isRootSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isRootSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }

                itemsIndexed(browsingPath, key = { idx, item -> "${idx}_${item.regionId}" }) { idx, node ->
                    val isTail = idx == browsingPath.lastIndex && !isSearching
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Surface(
                            shape = RoundedCornerShape(100.dp),
                            color = if (isTail) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(100.dp))
                                .clickable {
                                    browsingPath = browsingPath.take(idx + 1)
                                    searchQuery = ""
                                }
                        ) {
                            Text(
                                text = node.regionName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isTail) FontWeight.Bold else FontWeight.Medium,
                                color = if (isTail) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Global Search Field across entire hierarchy
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Пошук області, району, Луцька…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Очистити")
                        }
                    }
                },
                singleLine = true,
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth()
            )

            // Quick confirmation at current level without descending further
            if (!isSearching && browsingPath.isNotEmpty()) {
                val activeNode = browsingPath.last()
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = { onRegionSelected(SelectedRegionConfig.fromPath(browsingPath)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = "Обрати цей рівень: ${activeNode.regionName}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // LoadingIndicator, Global Search Matches, or Current Depth List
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
                            text = "Нічого не знайдено",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    !isSearching && currentLevelList.isEmpty() -> {
                        Text(
                            text = "Немає підпорядкованих регіонів",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }
                    isSearching -> {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            itemsIndexed(
                                searchMatches,
                                key = { idx, match -> "${idx}_${match.node.regionId}" }
                            ) { index, match ->
                                val node = match.node
                                val hasChildren = node.regionChildIds.isNotEmpty()
                                val isSelected = currentRegion.activeRegionId == node.regionId
                                val itemShape = groupedItemShape(index, searchMatches.size)
                                val parentPathText = match.path.dropLast(1).joinToString(" • ") { it.regionName }
                                val typeLabel = regionTypeUkrainianLabel(node.regionType)
                                val supportingText = if (parentPathText.isNotEmpty()) {
                                    "$typeLabel • $parentPathText"
                                } else {
                                    typeLabel
                                }

                                Surface(
                                    shape = itemShape,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(itemShape)
                                        .clickable {
                                            if (hasChildren) {
                                                browsingPath = match.path
                                                searchQuery = ""
                                            } else {
                                                onRegionSelected(SelectedRegionConfig.fromPath(match.path))
                                            }
                                        }
                                ) {
                                    ListItem(
                                        headlineContent = {
                                            Text(
                                                text = node.regionName,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                            )
                                        },
                                        supportingContent = {
                                            Text(
                                                text = supportingText,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        leadingContent = {
                                            Icon(
                                                imageVector = if (match.path.size == 1) {
                                                    Icons.Rounded.Public
                                                } else {
                                                    Icons.Rounded.LocationOn
                                                },
                                                contentDescription = null,
                                                tint = if (isSelected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.primary
                                                }
                                            )
                                        },
                                        trailingContent = {
                                            if (hasChildren) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    TextButton(
                                                        onClick = {
                                                            onRegionSelected(SelectedRegionConfig.fromPath(match.path))
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                    ) {
                                                        Text("Обрати", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                    Icon(
                                                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                                        contentDescription = null
                                                    )
                                                }
                                            } else if (isSelected) {
                                                Icon(
                                                    Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        },
                                        colors = ListItemDefaults.colors(
                                            containerColor = Color.Transparent
                                        )
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        AnimatedContent(
                            targetState = browsingPath.size to currentLevelList,
                            label = "region_step"
                        ) { (_, nodes) ->
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                contentPadding = PaddingValues(bottom = 12.dp)
                            ) {
                                itemsIndexed(nodes, key = { _, item -> item.regionId }) { index, node ->
                                    val isSelected = currentRegion.activeRegionId == node.regionId
                                    val itemShape = groupedItemShape(index, nodes.size)
                                    val hasChildren = node.regionChildIds.isNotEmpty()
                                    val typeLabel = regionTypeUkrainianLabel(node.regionType)
                                    val supportingText = if (hasChildren) {
                                        "$typeLabel • ${node.regionChildIds.size} підпорядкованих"
                                    } else {
                                        typeLabel
                                    }

                                    Surface(
                                        shape = itemShape,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(itemShape)
                                            .clickable {
                                                val nextPath = browsingPath + node
                                                if (hasChildren) {
                                                    browsingPath = nextPath
                                                } else {
                                                    onRegionSelected(SelectedRegionConfig.fromPath(nextPath))
                                                }
                                            }
                                    ) {
                                        ListItem(
                                            headlineContent = {
                                                Text(
                                                    text = node.regionName,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                                )
                                            },
                                            supportingContent = {
                                                Text(
                                                    text = supportingText,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            leadingContent = {
                                                Icon(
                                                    imageVector = if (browsingPath.isEmpty()) {
                                                        Icons.Rounded.Public
                                                    } else {
                                                        Icons.Rounded.LocationOn
                                                    },
                                                    contentDescription = null,
                                                    tint = if (isSelected) {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.primary
                                                    }
                                                )
                                            },
                                            trailingContent = {
                                                if (hasChildren) {
                                                    Icon(
                                                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                                        contentDescription = null
                                                    )
                                                } else if (isSelected) {
                                                    Icon(
                                                        Icons.Rounded.CheckCircle,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            },
                                            colors = ListItemDefaults.colors(
                                                containerColor = Color.Transparent
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bottom confirm bar when inside a region
            if (browsingPath.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Скасувати")
                    }
                    Button(
                        onClick = { onRegionSelected(SelectedRegionConfig.fromPath(browsingPath)) },
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Text("Підтвердити")
                    }
                }
            }
            if (!currentRegion.isEmpty) {
                TextButton(
                    onClick = onClearRegion,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 8.dp)
                ) {
                    Text(
                        text = "Прибрати регіон (без сповіщень)",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

private fun findPathInTree(roots: List<RegionNode>, targetId: String): List<RegionNode> {
    if (targetId.isBlank()) return emptyList()
    for (node in roots) {
        if (node.regionId == targetId) return listOf(node)
        if (node.regionChildIds.isNotEmpty()) {
            val childPath = findPathInTree(node.regionChildIds, targetId)
            if (childPath.isNotEmpty()) return listOf(node) + childPath
        }
    }
    return emptyList()
}

private fun flattenMatches(
    roots: List<RegionNode>,
    query: String,
    prefix: List<RegionNode> = emptyList(),
    maxResults: Int = 100
): List<SearchRegionMatch> {
    val results = mutableListOf<SearchRegionMatch>()
    fun dfs(nodes: List<RegionNode>, path: List<RegionNode>) {
        for (node in nodes) {
            if (results.size >= maxResults) return
            val nextPath = path + node
            if (node.regionName.contains(query, ignoreCase = true)) {
                results.add(SearchRegionMatch(nextPath))
            }
            if (node.regionChildIds.isNotEmpty() && results.size < maxResults) {
                dfs(node.regionChildIds, nextPath)
            }
        }
    }
    dfs(roots, prefix)
    return results
}

private fun groupedItemShape(index: Int, totalCount: Int): RoundedCornerShape {
    return when {
        totalCount == 1 -> RoundedCornerShape(20.dp)
        index == 0 -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
        index == totalCount - 1 -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
        else -> RoundedCornerShape(6.dp)
    }
}
